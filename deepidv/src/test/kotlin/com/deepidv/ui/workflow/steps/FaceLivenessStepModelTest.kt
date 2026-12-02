@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.workflow.steps

import com.deepidv.ConflictInfo
import com.deepidv.DeepIDVException
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessCompletePayload
import com.deepidv.LivenessSession
import com.deepidv.LivenessStartPayload
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepStatus
import com.deepidv.ui.workflow.StepRecorder
import com.deepidv.ui.workflow.WorkflowCopy
import com.deepidv.ui.workflow.envelope
import com.deepidv.ui.workflow.serverFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private fun livenessSession(id: String = "live-1") = LivenessSession(
    livenessSessionId = id,
    region = "us-east-1",
    credentials = LivenessSession.Credentials(
        accessKeyId = "ASIA123",
        secretAccessKey = "shh",
        sessionToken = "token-abc",
        expiration = "2026-08-18T12:15:00Z",
    ),
    expiresAt = "2026-08-18T12:15:00Z",
)

private fun startEnvelope(id: String = "live-1"): StepSubmissionResult<LivenessStartPayload> =
    envelope(
        payload = LivenessStartPayload(livenessSession(id)),
        stepId = WorkflowStepId.FACE_LIVENESS,
        stepStatus = WorkflowStepStatus.IN_PROGRESS,
    )

private fun completeEnvelope(
    passed: Boolean = true,
    stepStatus: WorkflowStepStatus = WorkflowStepStatus.COMPLETED,
    currentStep: Int? = null,
    attemptsRemaining: Int? = 2,
    failure: WorkflowFailure? = null,
    sessionStatus: SessionStatus = SessionStatus.SUBMITTED,
    sessionProgress: SessionProgress = SessionProgress.COMPLETED,
): StepSubmissionResult<LivenessCompletePayload> = envelope(
    payload = LivenessCompletePayload(
        LivenessCompletePayload.Outcome(
            status = if (passed) "SUCCEEDED" else "FAILED",
            confidence = if (passed) 93.5 else 12.0,
            passed = passed,
        ),
    ),
    stepId = WorkflowStepId.FACE_LIVENESS,
    stepStatus = stepStatus,
    currentStep = currentStep,
    attemptsRemaining = attemptsRemaining,
    sessionStatus = sessionStatus,
    sessionProgress = sessionProgress,
    failure = failure,
)

class FaceLivenessStepModelTest {

    private fun TestScope.model(
        recorder: StepRecorder,
        starts: MutableList<Unit> = mutableListOf(),
        attemptsRemaining: Int? = 3,
        startStep: suspend () -> StepSubmissionResult<LivenessStartPayload> = { startEnvelope() },
        completeStep: suspend () -> StepSubmissionResult<LivenessCompletePayload> = {
            completeEnvelope()
        },
    ) = FaceLivenessStepModel(
        scope = this,
        startStep = {
            starts += Unit
            startStep()
        },
        completeStep = completeStep,
        initialAttemptsRemaining = attemptsRemaining,
        onCompleted = recorder.onCompleted,
        onFailed = recorder.onFailed,
    )

    @Test
    fun `a challenge that passes runs start, detector, complete`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder)

        model.start()
        advanceUntilIdle()
        val presenting = assertIs<FaceLivenessStepModel.State.Presenting>(model.state.value)
        assertEquals("live-1", presenting.session.livenessSessionId)

        model.detectorCompleted(Result.success(Unit))
        advanceUntilIdle()

        val outcome = recorder.outcome()
        assertEquals(WorkflowStepId.FACE_LIVENESS, outcome.stepId)
        assertEquals(WorkflowStepStatus.COMPLETED, outcome.stepStatus)
        assertEquals(1, outcome.attempts)
        assertEquals(FaceLivenessStepModel.State.Finished, model.state.value)
    }

    @Test
    fun `a verdict that went against the person with budget left offers another go`() = runTest {
        val recorder = StepRecorder()
        val starts = mutableListOf<Unit>()
        val model = model(
            recorder,
            starts,
            completeStep = {
                completeEnvelope(
                    passed = false,
                    stepStatus = WorkflowStepStatus.IN_PROGRESS,
                    currentStep = 1,
                    attemptsRemaining = 1,
                    failure = serverFailure(isRetryable = true),
                    sessionStatus = SessionStatus.STARTED,
                    sessionProgress = SessionProgress.STARTED,
                )
            },
        )
        model.start()
        advanceUntilIdle()
        model.detectorCompleted(Result.success(Unit))
        advanceUntilIdle()

        val retry = assertIs<FaceLivenessStepModel.State.Retry>(model.state.value)
        // The server's own wording is for logs; the applicant only sees SDK copy.
        assertEquals(WorkflowCopy.STEP_RETRY, retry.message)
        assertEquals(1, retry.attemptsRemaining)
        assertEquals(0, recorder.count)
        assertEquals(1, starts.size)

        model.retry()
        advanceUntilIdle()

        // Sessions are single-use, so going again mints a new one.
        assertEquals(2, starts.size)
        assertIs<FaceLivenessStepModel.State.Presenting>(model.state.value)
    }

    @Test
    fun `a verdict that went against the person with no budget left is the outcome`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            completeStep = {
                completeEnvelope(
                    passed = false,
                    stepStatus = WorkflowStepStatus.FAILED,
                    currentStep = 1,
                    attemptsRemaining = 0,
                    failure = serverFailure(isRetryable = false),
                    sessionStatus = SessionStatus.STARTED,
                    sessionProgress = SessionProgress.STARTED,
                )
            },
        )
        model.start()
        advanceUntilIdle()
        model.detectorCompleted(Result.success(Unit))
        advanceUntilIdle()

        val outcome = recorder.outcome()
        assertEquals(WorkflowStepStatus.FAILED, outcome.stepStatus)
        assertEquals(serverFailure(isRetryable = false), outcome.failure)
        assertEquals(0, outcome.attemptsRemaining)
    }

    @Test
    fun `a terminal envelope is reported even when the attempt did not pass`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            completeStep = {
                completeEnvelope(
                    passed = false,
                    stepStatus = WorkflowStepStatus.FAILED,
                    currentStep = null,
                    attemptsRemaining = 1,
                    sessionStatus = SessionStatus.FAILED,
                )
            },
        )
        model.start()
        advanceUntilIdle()
        model.detectorCompleted(Result.success(Unit))
        advanceUntilIdle()

        assertTrue(recorder.outcome().isTerminalRun)
        assertEquals(SessionStatus.FAILED, recorder.outcome().sessionStatus)
    }

    @Test
    fun `the attempt counter counts verdicts, not sessions`() = runTest {
        val recorder = StepRecorder()
        var verdicts = 0
        val model = model(
            recorder,
            completeStep = {
                verdicts++
                if (verdicts == 1) {
                    completeEnvelope(
                        passed = false,
                        stepStatus = WorkflowStepStatus.IN_PROGRESS,
                        currentStep = 1,
                        attemptsRemaining = 1,
                        sessionStatus = SessionStatus.STARTED,
                        sessionProgress = SessionProgress.STARTED,
                    )
                } else {
                    completeEnvelope()
                }
            },
        )
        model.start()
        advanceUntilIdle()
        model.detectorCompleted(Result.success(Unit))
        advanceUntilIdle()
        model.retry()
        advanceUntilIdle()
        model.detectorCompleted(Result.success(Unit))
        advanceUntilIdle()

        assertEquals(2, recorder.outcome().attempts)
    }

    @Test
    fun `a detector that broke down on its own terms is offered another go`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()

        model.detectorCompleted(
            Result.failure(DeepIDVException.faceLivenessProviderError("the stream dropped")),
        )

        val retry = assertIs<FaceLivenessStepModel.State.Retry>(model.state.value)
        assertEquals(WorkflowCopy.STEP_RETRY, retry.message)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `a person who backs out of the challenge ends the step`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()

        model.detectorCompleted(Result.failure(DeepIDVException.cancelled("closed the detector")))

        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.failure().kind)
    }

    @Test
    fun `a step that was never started is not something to wait on`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            completeStep = {
                throw DeepIDVException.conflict(
                    message = "not started",
                    info = ConflictInfo(
                        currentStep = 1,
                        stepId = "FACE_LIVENESS",
                        failureReason = "FACE_LIVENESS_NOT_STARTED",
                    ),
                )
            },
        )
        model.start()
        advanceUntilIdle()
        model.detectorCompleted(Result.success(Unit))
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CONFLICT, recorder.failure().kind)
        assertEquals("FACE_LIVENESS_NOT_STARTED", recorder.failure().conflict?.failureReason)
    }

    @Test
    fun `a verdict that timed out is offered another go`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            completeStep = { throw DeepIDVException.timeout("still not ready after 20s") },
        )
        model.start()
        advanceUntilIdle()
        model.detectorCompleted(Result.success(Unit))
        advanceUntilIdle()

        assertIs<FaceLivenessStepModel.State.Retry>(model.state.value)
    }

    @Test
    fun `a session that cannot be minted with no budget left ends the step`() = runTest {
        val recorder = StepRecorder()
        val model = model(
            recorder,
            attemptsRemaining = 0,
            startStep = { throw DeepIDVException.network("no route") },
        )
        model.start()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.NETWORK, recorder.failure().kind)
    }

    @Test
    fun `cancelling ends the step wherever it had got to`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()

        model.cancel()

        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.failure().kind)
        assertEquals(FaceLivenessStepModel.State.Finished, model.state.value)
    }

    @Test
    fun `nothing that arrives after the step reported changes it`() = runTest {
        val recorder = StepRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()
        model.detectorCompleted(Result.success(Unit))
        advanceUntilIdle()

        model.detectorCompleted(Result.success(Unit))
        model.cancel()
        model.retry()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
    }

    @Test
    fun `starting twice mints one session`() = runTest {
        val recorder = StepRecorder()
        val starts = mutableListOf<Unit>()
        val model = model(recorder, starts)

        model.start()
        model.start()
        advanceUntilIdle()

        assertEquals(1, starts.size)
    }
}
