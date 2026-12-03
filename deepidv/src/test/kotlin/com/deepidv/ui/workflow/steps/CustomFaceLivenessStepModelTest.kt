package com.deepidv.ui.workflow.steps

import com.deepidv.ApiErrorCode
import com.deepidv.ConflictInfo
import com.deepidv.CustomLivenessSession
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.R
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepStatus
import com.deepidv.ui.capture.FakeCameraAuthorizer
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.liveness.CustomFaceLivenessModel
import com.deepidv.ui.liveness.StubCustomFaceLivenessService
import com.deepidv.ui.liveness.movementScript
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.workflow.FailureCopy
import com.deepidv.ui.workflow.StepRecorder
import com.deepidv.ui.workflow.state
import com.deepidv.ui.workflow.stepState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private fun livenessFailure(code: WorkflowFailure.Code): WorkflowFailure = WorkflowFailure(
    code = code,
    category = WorkflowFailure.Category.LIVENESS,
    userAction = WorkflowFailure.UserAction.RETRY_LIVENESS,
    isRetryable = true,
    message = "server text",
)

/** The run as a state read reports it, with the liveness step alone in it. */
private fun livenessState(
    status: WorkflowStepStatus,
    attempts: Int,
    currentStep: Int?,
    attemptsRemaining: Int?,
    failure: WorkflowFailure? = null,
    sessionStatus: SessionStatus = SessionStatus.PENDING,
    progress: SessionProgress = SessionProgress.STARTED,
): WorkflowExecutionState = state(
    currentStep = currentStep,
    status = sessionStatus,
    sessionProgress = progress,
    attemptsRemaining = attemptsRemaining,
    steps = listOf(stepState(WorkflowStepId.FACE_LIVENESS, status, attempts, failure)),
)

private val live = FaceLivenessResult(FaceLivenessResult.Status.SUCCEEDED, 91.0, true)
private val notLive = FaceLivenessResult(FaceLivenessResult.Status.SUCCEEDED, 40.0, false)

/** Hands out the state reads in order, and counts them (iOS `StepSpy`). */
private class StateReads(private val reads: List<Result<WorkflowExecutionState>>) {
    var calls = 0
        private set

    /** When set, the next read suspends until it completes. */
    var gate: CompletableDeferred<Unit>? = null

    val fetch: suspend () -> WorkflowExecutionState = {
        val next = reads[calls]
        calls++
        gate?.await()
        next.getOrThrow()
    }
}

class CustomFaceLivenessStepModelTest {

    private val recorder = StepRecorder()

    private fun TestScope.model(
        reads: StateReads,
        attemptsRemaining: Int? = null,
    ) = CustomFaceLivenessStepModel(
        attemptsRemaining = attemptsRemaining,
        fetchState = reads.fetch,
        scope = this,
        onStepCompleted = recorder.onCompleted,
        onStepFailed = recorder.onFailed,
    )

    // iOS: passedAttemptCompletesStepFromServerState
    @Test fun `a passed attempt completes the step from server state`() = runTest {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(
                        WorkflowStepStatus.COMPLETED,
                        attempts = 1,
                        currentStep = null,
                        attemptsRemaining = 2,
                        sessionStatus = SessionStatus.SUBMITTED,
                        progress = SessionProgress.COMPLETED,
                    ),
                ),
            ),
        )
        val model = model(reads, attemptsRemaining = 3)

        model.attemptFinished(Result.success(live))
        assertEquals(CustomFaceLivenessStepModel.State.SYNCING, model.state.value)
        advanceUntilIdle()

        assertEquals(CustomFaceLivenessStepModel.State.FINISHED, model.state.value)
        assertEquals(1, reads.calls)
        assertEquals(1, recorder.count)
        val outcome = recorder.outcome()
        assertEquals(WorkflowStepId.FACE_LIVENESS, outcome.stepId)
        assertEquals(WorkflowStepStatus.COMPLETED, outcome.stepStatus)
        assertEquals(1, outcome.attempts)
        assertNull(outcome.currentStep)
        assertEquals(SessionStatus.SUBMITTED, outcome.sessionStatus)
        assertTrue(outcome.isTerminalRun)
        assertNull(recorder.failed)
    }

    // iOS: notLiveWithBudgetLeftHandsScreenBackForRetry
    @Test fun `not live with budget left hands the screen back for retry`() = runTest {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(
                        WorkflowStepStatus.PENDING,
                        attempts = 1,
                        currentStep = 1,
                        attemptsRemaining = 1,
                        failure = livenessFailure(WorkflowFailure.Code.LIVENESS_FAILED),
                    ),
                ),
            ),
        )
        val model = model(reads, attemptsRemaining = 2)

        model.attemptFinished(Result.success(notLive))
        advanceUntilIdle()

        assertEquals(CustomFaceLivenessStepModel.State.RUNNING, model.state.value)
        assertEquals(1, model.attemptsRemaining)
        assertEquals(0, recorder.count)
    }

    // iOS: notLiveAfterLastAttemptCompletesFailedStep
    @Test fun `not live after the last attempt completes the failed step`() = runTest {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(
                        WorkflowStepStatus.FAILED,
                        attempts = 2,
                        currentStep = null,
                        attemptsRemaining = 0,
                        failure = livenessFailure(WorkflowFailure.Code.LIVENESS_FAILED),
                        sessionStatus = SessionStatus.FAILED,
                        progress = SessionProgress.COMPLETED,
                    ),
                ),
            ),
        )
        val model = model(reads, attemptsRemaining = 1)

        model.attemptFinished(Result.success(notLive))
        advanceUntilIdle()

        assertEquals(CustomFaceLivenessStepModel.State.FINISHED, model.state.value)
        assertEquals(1, recorder.count)
        val outcome = recorder.outcome()
        assertEquals(WorkflowStepStatus.FAILED, outcome.stepStatus)
        assertEquals(livenessFailure(WorkflowFailure.Code.LIVENESS_FAILED), outcome.failure)
        assertEquals(2, outcome.attempts)
    }

    // iOS: secondAttemptAfterRetryCompletes
    @Test fun `a second attempt after retry completes`() = runTest {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(WorkflowStepStatus.PENDING, attempts = 1, currentStep = 1, attemptsRemaining = 1),
                ),
                Result.success(
                    livenessState(
                        WorkflowStepStatus.COMPLETED,
                        attempts = 2,
                        currentStep = null,
                        attemptsRemaining = 1,
                        sessionStatus = SessionStatus.SUBMITTED,
                        progress = SessionProgress.COMPLETED,
                    ),
                ),
            ),
        )
        val model = model(reads, attemptsRemaining = 2)

        model.attemptFinished(Result.success(notLive))
        advanceUntilIdle()
        assertEquals(CustomFaceLivenessStepModel.State.RUNNING, model.state.value)

        model.attemptFinished(Result.success(live))
        advanceUntilIdle()
        assertEquals(CustomFaceLivenessStepModel.State.FINISHED, model.state.value)
        assertEquals(2, reads.calls)
        assertEquals(1, recorder.count)
        assertEquals(2, recorder.outcome().attempts)
    }

    // iOS: cancellationFailsStepWithoutFetching
    @Test fun `cancellation fails the step without fetching`() = runTest {
        val reads = StateReads(emptyList())
        val model = model(reads)

        model.attemptFinished(Result.failure(DeepIDVException.cancelled("Face liveness was cancelled.")))

        assertEquals(CustomFaceLivenessStepModel.State.FINISHED, model.state.value)
        assertEquals(0, reads.calls)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.failure().kind)
        assertEquals(1, recorder.count)
        assertNull(recorder.completed)
    }

    // iOS: permissionDeniedFailsStep
    @Test fun `permission denied fails the step`() = runTest {
        val model = model(StateReads(emptyList()))

        model.attemptFinished(Result.failure(DeepIDVException.cameraPermissionDenied("Camera access is required.")))

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.failure().kind)
        assertEquals(1, recorder.count)
    }

    // iOS: transientErrorStaysOnCustomViewForItsOwnRetry
    @Test fun `a transient error stays on the liveness screen for its own retry`() = runTest {
        val model = model(StateReads(emptyList()), attemptsRemaining = 2)

        model.attemptFinished(Result.failure(DeepIDVException.network("Liveness frame upload failed")))

        assertEquals(CustomFaceLivenessStepModel.State.RUNNING, model.state.value)
        assertEquals(0, recorder.count)
    }

    // iOS: transientErrorWithNoBudgetFailsStep
    @Test fun `a transient error with no budget fails the step`() = runTest {
        val model = model(StateReads(emptyList()), attemptsRemaining = 0)

        model.attemptFinished(Result.failure(DeepIDVException.network("Liveness frame upload failed")))

        assertEquals(CustomFaceLivenessStepModel.State.FINISHED, model.state.value)
        assertEquals(DeepIDVException.Kind.NETWORK, recorder.failure().kind)
        assertEquals(1, recorder.count)
    }

    @Test fun `every retryable kind stays on the liveness screen while budget remains`() = runTest {
        val retryable = listOf(
            DeepIDVException.network("n"),
            DeepIDVException.timeout("t"),
            DeepIDVException.rateLimit("r"),
            DeepIDVException.serviceUnavailable("s"),
            DeepIDVException.api("a"),
            DeepIDVException.captureFailed("c"),
        )
        for (budget in listOf(null, 1)) {
            retryable.forEach { error ->
                val model = model(StateReads(emptyList()), attemptsRemaining = budget)
                model.attemptFinished(Result.failure(error))
                assertEquals(
                    CustomFaceLivenessStepModel.State.RUNNING,
                    model.state.value,
                    "for ${error.kind} with budget $budget",
                )
            }
        }
        assertEquals(0, recorder.count)
    }

    // iOS: fetchStateFailureFailsStep
    @Test fun `a state read failure fails the step`() = runTest {
        val reads = StateReads(listOf(Result.failure(DeepIDVException.serviceUnavailable("down"))))
        val model = model(reads)

        model.attemptFinished(Result.success(live))
        advanceUntilIdle()

        assertEquals(CustomFaceLivenessStepModel.State.FINISHED, model.state.value)
        assertEquals(DeepIDVException.Kind.SERVICE_UNAVAILABLE, recorder.failure().kind)
        assertEquals(1, recorder.count)
    }

    @Test fun `a foreign state read failure is a network failure`() = runTest {
        val reads = StateReads(listOf(Result.failure(IllegalStateException("boom"))))
        val model = model(reads)

        model.attemptFinished(Result.success(live))
        advanceUntilIdle()

        val error = recorder.failure()
        assertEquals(DeepIDVException.Kind.NETWORK, error.kind)
        assertEquals("Face liveness failed unexpectedly.", error.message)
        assertIs<IllegalStateException>(error.cause)
    }

    // iOS: missingStepInStateIsValidationFailure
    @Test fun `a state without the step is a validation failure`() = runTest {
        val reads = StateReads(
            listOf(Result.success(state(currentStep = 0, attemptsRemaining = null, steps = emptyList()))),
        )
        val model = model(reads)

        model.attemptFinished(Result.success(live))
        advanceUntilIdle()

        val error = recorder.failure()
        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals("Workflow state has no 'FACE_LIVENESS' step.", error.message)
    }

    // iOS: livenessIDMismatchPublishesTheMismatchCopyAndKeepsRunning
    @Test fun `a liveness id mismatch publishes the mismatch copy and keeps running`() = runTest {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(
                        WorkflowStepStatus.IN_PROGRESS,
                        attempts = 1,
                        currentStep = 1,
                        attemptsRemaining = 1,
                        failure = livenessFailure(WorkflowFailure.Code.LIVENESS_ID_MISMATCH),
                    ),
                ),
            ),
        )
        val model = model(reads, attemptsRemaining = 2)
        assertNull(model.retryCopy.value)

        model.attemptFinished(Result.success(notLive))
        advanceUntilIdle()

        assertEquals(CustomFaceLivenessStepModel.State.RUNNING, model.state.value)
        assertEquals(
            FailureCopy(
                UiText.Res(R.string.deepidv_your_face_check_doesnt_match_your_id),
                UiText.Res(R.string.deepidv_please_make_sure_you_the_person_on_the_id_complete_the_face_check),
            ),
            model.retryCopy.value,
        )
        assertEquals(0, recorder.count)
    }

    // iOS: livenessFailedPublishesTheGenericLivenessCopy
    @Test fun `liveness failed publishes the generic liveness copy`() = runTest {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(
                        WorkflowStepStatus.IN_PROGRESS,
                        attempts = 1,
                        currentStep = 1,
                        attemptsRemaining = null,
                        failure = livenessFailure(WorkflowFailure.Code.LIVENESS_FAILED),
                    ),
                ),
            ),
        )
        val model = model(reads)

        model.attemptFinished(Result.success(notLive))
        advanceUntilIdle()

        assertEquals(CustomFaceLivenessStepModel.State.RUNNING, model.state.value)
        assertEquals(
            FailureCopy(
                UiText.Res(R.string.deepidv_we_couldnt_verify_you),
                UiText.Res(R.string.deepidv_follow_the_on_screen_prompts_in_good_light_then_try_again),
            ),
            model.retryCopy.value,
        )
    }

    // iOS: uploadIncompleteConflictStaysOnCustomViewWhileBudgetRemains
    @Test fun `an upload-incomplete conflict stays on the liveness screen while budget remains`() = runTest {
        val reads = StateReads(emptyList())
        val model = model(reads, attemptsRemaining = 1)

        model.attemptFinished(
            Result.failure(
                DeepIDVException.conflict(
                    "Frames missing",
                    ConflictInfo(1, "FACE_LIVENESS"),
                    apiCode = ApiErrorCode.LIVENESS_UPLOAD_INCOMPLETE,
                ),
            ),
        )

        assertEquals(CustomFaceLivenessStepModel.State.RUNNING, model.state.value)
        assertEquals(0, reads.calls)
        assertEquals(0, recorder.count)
    }

    // iOS: otherConflictsStillFailTheStep
    @Test fun `other conflicts still fail the step`() = runTest {
        val model = model(StateReads(emptyList()), attemptsRemaining = 1)

        model.attemptFinished(
            Result.failure(DeepIDVException.conflict("Wrong step", null, apiCode = ApiErrorCode.STEP_OUT_OF_ORDER)),
        )

        assertEquals(CustomFaceLivenessStepModel.State.FINISHED, model.state.value)
        assertEquals(DeepIDVException.Kind.CONFLICT, recorder.failure().kind)
        assertEquals(1, recorder.count)
    }

    // iOS: cancelAfterCompletionIsIgnored
    @Test fun `cancel after completion is ignored`() = runTest {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(
                        WorkflowStepStatus.COMPLETED,
                        attempts = 1,
                        currentStep = null,
                        attemptsRemaining = null,
                        sessionStatus = SessionStatus.SUBMITTED,
                        progress = SessionProgress.COMPLETED,
                    ),
                ),
            ),
        )
        val model = model(reads)

        model.attemptFinished(Result.success(live))
        advanceUntilIdle()
        model.cancel()

        assertEquals(1, recorder.count)
        assertTrue(recorder.completed != null)
        assertNull(recorder.failed)
    }

    @Test fun `a result that lands after cancel is ignored`() = runTest {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(
                        WorkflowStepStatus.COMPLETED,
                        attempts = 1,
                        currentStep = null,
                        attemptsRemaining = null,
                        sessionStatus = SessionStatus.SUBMITTED,
                        progress = SessionProgress.COMPLETED,
                    ),
                ),
            ),
        )
        val gate = CompletableDeferred<Unit>().also { reads.gate = it }
        val model = model(reads)

        model.attemptFinished(Result.success(live))
        advanceUntilIdle()
        assertEquals(CustomFaceLivenessStepModel.State.SYNCING, model.state.value)
        model.cancel()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.failure().kind)
        assertNull(recorder.completed)
        assertEquals(CustomFaceLivenessStepModel.State.FINISHED, model.state.value)
    }

    @Test fun `an attempt result while syncing is ignored`() = runTest {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(WorkflowStepStatus.PENDING, attempts = 1, currentStep = 1, attemptsRemaining = 1),
                ),
            ),
        )
        val gate = CompletableDeferred<Unit>().also { reads.gate = it }
        val model = model(reads, attemptsRemaining = 2)

        model.attemptFinished(Result.success(notLive))
        advanceUntilIdle()
        model.attemptFinished(Result.failure(DeepIDVException.cancelled("Face liveness was cancelled.")))

        assertEquals(CustomFaceLivenessStepModel.State.SYNCING, model.state.value)
        assertEquals(0, recorder.count)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(CustomFaceLivenessStepModel.State.RUNNING, model.state.value)
        assertEquals(0, recorder.count)
    }

    // ---- The pair kept in the step-model slot ----

    /** A step and a real attempt model over a stub service, reconciled to RUNNING with Try again offered. */
    private fun TestScope.notLiveWithRetryOffered(): CustomFaceLivenessStepModels {
        val reads = StateReads(
            listOf(
                Result.success(
                    livenessState(
                        WorkflowStepStatus.PENDING,
                        attempts = 1,
                        currentStep = 1,
                        attemptsRemaining = 1,
                        failure = livenessFailure(WorkflowFailure.Code.LIVENESS_FAILED),
                    ),
                ),
            ),
        )
        val step = model(reads, attemptsRemaining = 2)
        val service = StubCustomFaceLivenessService(movementScript, result = notLive)
        val attempt = CustomFaceLivenessModel(
            service = service,
            sessionId = "sess-1",
            scope = this,
            authorizer = FakeCameraAuthorizer(CameraAuthorizationStatus.AUTHORIZED),
            onResult = step::attemptFinished,
        )
        attempt.begin()
        advanceUntilIdle()
        attempt.submit(listOf(byteArrayOf(1)), "[]".encodeToByteArray(), null)
        advanceUntilIdle()
        assertIs<CustomFaceLivenessModel.State.Finished>(attempt.state.value)
        assertEquals(CustomFaceLivenessStepModel.State.RUNNING, step.state.value)
        return CustomFaceLivenessStepModels(step, attempt)
    }

    @Test fun `cancel from the result screen ends the step`() = runTest {
        val models = notLiveWithRetryOffered()

        models.cancel()
        models.cancel()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.failure().kind)
        assertEquals(CustomFaceLivenessStepModel.State.FINISHED, models.step.state.value)
    }

    /** A step and a real attempt model whose session could not be created: the attempt's error screen. */
    private fun TestScope.onTheErrorScreen(): Pair<CustomFaceLivenessStepModels, StubCustomFaceLivenessService> {
        val step = model(StateReads(emptyList()), attemptsRemaining = 2)
        val service = StubCustomFaceLivenessService(movementScript).apply {
            createError = DeepIDVException.serviceUnavailable("down")
        }
        val attempt = CustomFaceLivenessModel(
            service = service,
            sessionId = "sess-1",
            scope = this,
            authorizer = FakeCameraAuthorizer(CameraAuthorizationStatus.AUTHORIZED),
            onResult = step::attemptFinished,
        )
        attempt.begin()
        advanceUntilIdle()
        assertIs<CustomFaceLivenessModel.State.Failed>(attempt.state.value)
        assertEquals(CustomFaceLivenessStepModel.State.RUNNING, step.state.value)
        assertEquals(0, recorder.count)
        return CustomFaceLivenessStepModels(step, attempt) to service
    }

    @Test fun `cancel on the error screen reports the real error`() = runTest {
        val (models, service) = onTheErrorScreen()

        models.dismissError()
        models.dismissError()
        models.cancel()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.SERVICE_UNAVAILABLE, recorder.failure().kind)
        assertEquals(1, service.createCount)
    }

    @Test fun `back on the error screen reports the real error`() = runTest {
        val (models, service) = onTheErrorScreen()

        models.back()
        models.back()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.SERVICE_UNAVAILABLE, recorder.failure().kind)
        assertEquals(1, service.createCount)
    }

    @Test fun `back on the result screen cancels the step`() = runTest {
        val models = notLiveWithRetryOffered()

        models.back()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.failure().kind)
    }

    @Test fun `back belongs to the attempt while it is in progress and to the step otherwise`() {
        val session = CustomLivenessSession("lv-1", movementScript)
        val running = CustomFaceLivenessStepModel.State.RUNNING
        val error = DeepIDVException.network("n")

        assertEquals(LivenessStepBack.NOT_OURS, livenessStepBack(running, CustomFaceLivenessModel.State.Idle))
        assertEquals(LivenessStepBack.NOT_OURS, livenessStepBack(running, CustomFaceLivenessModel.State.Creating))
        assertEquals(
            LivenessStepBack.NOT_OURS,
            livenessStepBack(running, CustomFaceLivenessModel.State.Capturing(session)),
        )
        assertEquals(LivenessStepBack.NOT_OURS, livenessStepBack(running, CustomFaceLivenessModel.State.Uploading))
        assertEquals(LivenessStepBack.NOT_OURS, livenessStepBack(running, CustomFaceLivenessModel.State.Fetching))
        assertEquals(
            LivenessStepBack.CANCEL,
            livenessStepBack(running, CustomFaceLivenessModel.State.Finished(notLive)),
        )
        assertEquals(
            LivenessStepBack.REPORT_ERROR,
            livenessStepBack(running, CustomFaceLivenessModel.State.Failed(error)),
        )
        assertEquals(
            LivenessStepBack.CANCEL,
            livenessStepBack(CustomFaceLivenessStepModel.State.SYNCING, CustomFaceLivenessModel.State.Finished(live)),
        )
        assertEquals(
            LivenessStepBack.NOT_OURS,
            livenessStepBack(CustomFaceLivenessStepModel.State.FINISHED, CustomFaceLivenessModel.State.Failed(error)),
        )
    }
}
