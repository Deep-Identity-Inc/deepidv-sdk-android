package com.deepidv.ui.workflow

import com.deepidv.DeepIDVException
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepStatus
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

class WorkflowFlowModelTest {

    private fun TestScope.model(
        recorder: RunRecorder,
        entry: suspend () -> WorkflowFlowModel.Entry = { WorkflowFlowModel.Entry.Created(session()) },
        fetchState: suspend (String) -> WorkflowExecutionState = { state(currentStep = null) },
        supportsStep: (WorkflowStepId) -> Boolean = { true },
    ) = WorkflowFlowModel(
        scope = this,
        entry = entry,
        fetchState = fetchState,
        supportsStep = supportsStep,
        onResult = recorder.record,
    )

    // MARK: entry

    @Test
    fun `a created session renders the step the server says is current`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder)

        model.start()
        advanceUntilIdle()

        assertEquals(WorkflowFlowModel.Phase.RunningStep(index = 0, generation = 1), model.phase.value)
        assertEquals("sess-1", model.sessionId)
        assertEquals(WorkflowStepId.ID_VERIFICATION, model.currentStepPlan?.stepId)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `a taken-over session is seeded from the state it is already in`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Started(state(currentStep = 1, attemptsRemaining = 2)) },
        )

        model.start()
        advanceUntilIdle()

        assertEquals(WorkflowFlowModel.Phase.RunningStep(index = 1, generation = 1), model.phase.value)
        assertEquals(WorkflowStepId.FACE_LIVENESS, model.currentStepPlan?.stepId)
        assertEquals(2, model.attemptsRemaining)
    }

    @Test
    fun `a session taken over in a terminal state reports straight away`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            entry = {
                WorkflowFlowModel.Entry.Started(
                    state(
                        currentStep = null,
                        status = SessionStatus.SUBMITTED,
                        sessionProgress = SessionProgress.COMPLETED,
                    ),
                )
            },
        )

        model.start()
        advanceUntilIdle()

        assertEquals(SessionStatus.SUBMITTED, recorder.success().sessionStatus)
        assertEquals(1, recorder.count)
    }

    @Test
    fun `a transient entry failure can be tried again`() = runTest {
        val recorder = RunRecorder()
        var attempts = 0
        val model = model(
            recorder,
            entry = {
                attempts++
                if (attempts == 1) throw DeepIDVException.network("no route to host")
                WorkflowFlowModel.Entry.Created(session())
            },
        )

        model.start()
        advanceUntilIdle()
        assertIs<WorkflowFlowModel.Phase.Failed>(model.phase.value)
        assertTrue(model.canRetryEntry)
        assertEquals(0, recorder.count)

        model.retryEntry()
        advanceUntilIdle()

        assertEquals(WorkflowFlowModel.Phase.RunningStep(index = 0, generation = 1), model.phase.value)
        assertEquals(2, attempts)
    }

    @Test
    fun `a session that cannot be taken over is dismiss only`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, entry = { throw conflict(currentStep = null, stepId = null) })

        model.start()
        advanceUntilIdle()

        assertFalse(model.canRetryEntry)
        assertEquals(0, recorder.count)

        model.dismissFailure()

        assertEquals(DeepIDVException.Kind.CONFLICT, recorder.error().kind)
        assertEquals(1, recorder.count)
    }

    @Test
    fun `retrying an entry that cannot be retried does nothing`() = runTest {
        val recorder = RunRecorder()
        var attempts = 0
        val model = model(
            recorder,
            entry = {
                attempts++
                throw conflict(currentStep = null, stepId = null)
            },
        )

        model.start()
        advanceUntilIdle()
        model.retryEntry()
        advanceUntilIdle()

        assertEquals(1, attempts)
    }

    @Test
    fun `anything that is not one of ours is wrapped before it reaches the host`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, entry = { throw IOException("socket closed") })

        model.start()
        advanceUntilIdle()
        model.dismissFailure()

        assertEquals(DeepIDVException.Kind.NETWORK, recorder.error().kind)
    }

    // MARK: step progression

    @Test
    fun `an envelope pointing at the next step renders it`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()

        model.stepCompleted(outcome(currentStep = 1, attemptsRemaining = 2))

        assertEquals(WorkflowFlowModel.Phase.RunningStep(index = 1, generation = 2), model.phase.value)
        assertEquals(WorkflowStepId.FACE_LIVENESS, model.currentStepPlan?.stepId)
        assertEquals(2, model.attemptsRemaining)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `a step that has moved on is no longer the one a cancellation reaches`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()
        var firstStepCancelled = false
        model.registerActiveStepCancellation { firstStepCancelled = true }

        // The first step reports and the run moves to the second, which has not
        // yet registered a hook of its own.
        model.stepCompleted(outcome(currentStep = 1, attemptsRemaining = 2))
        model.cancel()

        assertFalse(firstStepCancelled)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `only the step on screen may register a cancellation hook`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder)
        var cancelled = false
        // Registered before the entry has resolved — nothing is on screen yet.
        model.registerActiveStepCancellation { cancelled = true }
        model.start()
        advanceUntilIdle()

        model.cancel()

        assertFalse(cancelled)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `an envelope with nowhere left to go finishes the run against the server`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            fetchState = {
                state(
                    currentStep = null,
                    status = SessionStatus.SUBMITTED,
                    sessionProgress = SessionProgress.COMPLETED,
                    steps = listOf(
                        stepState(WorkflowStepId.ID_VERIFICATION, WorkflowStepStatus.COMPLETED, attempts = 2),
                        stepState(WorkflowStepId.FACE_LIVENESS, WorkflowStepStatus.COMPLETED, attempts = 1),
                    ),
                )
            },
        )
        model.start()
        advanceUntilIdle()

        model.stepCompleted(outcome(currentStep = null))
        advanceUntilIdle()

        val result = recorder.success()
        assertEquals(SessionStatus.SUBMITTED, result.sessionStatus)
        assertEquals(SessionProgress.COMPLETED, result.sessionProgress)
        // The confirmation read is what the result is built from, not the tally.
        assertEquals(listOf(2, 1), result.steps.map { it.attempts })
        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
    }

    @Test
    fun `a terminal session status finishes the run even with a step index left`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, fetchState = { state(currentStep = null, status = SessionStatus.COMPLETED) })
        model.start()
        advanceUntilIdle()

        model.stepCompleted(outcome(currentStep = 1, sessionStatus = SessionStatus.COMPLETED))
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(SessionStatus.COMPLETED, recorder.success().sessionStatus)
    }

    @Test
    fun `a spent attempt budget is an outcome, not a failure`() = runTest {
        val documentFailure = WorkflowFailure(
            code = WorkflowFailure.Code("DOCUMENT_UNREADABLE"),
            category = WorkflowFailure.Category.DOCUMENT,
            userAction = WorkflowFailure.UserAction.RETAKE_DOCUMENT,
            isRetryable = false,
            message = "m",
        )
        val recorder = RunRecorder()
        val model = model(
            recorder,
            fetchState = {
                state(
                    currentStep = null,
                    status = SessionStatus.FAILED,
                    sessionProgress = SessionProgress.COMPLETED,
                    attemptsRemaining = 0,
                    steps = listOf(
                        stepState(
                            WorkflowStepId.ID_VERIFICATION,
                            WorkflowStepStatus.FAILED,
                            attempts = 3,
                            failure = documentFailure,
                        ),
                        stepState(WorkflowStepId.FACE_LIVENESS, WorkflowStepStatus.SKIPPED),
                    ),
                )
            },
        )
        model.start()
        advanceUntilIdle()

        model.stepCompleted(
            outcome(
                stepStatus = WorkflowStepStatus.FAILED,
                currentStep = null,
                attemptsRemaining = 0,
                sessionStatus = SessionStatus.FAILED,
                failure = documentFailure,
            ),
        )
        advanceUntilIdle()

        val result = recorder.success()
        assertEquals(SessionStatus.FAILED, result.sessionStatus)
        assertEquals(documentFailure, result.steps.first().failure)
    }

    @Test
    fun `a confirmation read that fails falls back to what the run collected`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, fetchState = { throw DeepIDVException.network("gone") })
        model.start()
        advanceUntilIdle()

        model.stepCompleted(
            outcome(
                currentStep = null,
                sessionStatus = SessionStatus.SUBMITTED,
                sessionProgress = SessionProgress.COMPLETED,
                attempts = 2,
            ),
        )
        advanceUntilIdle()

        val result = recorder.success()
        assertEquals("sess-1", result.sessionId)
        assertEquals(SessionStatus.SUBMITTED, result.sessionStatus)
        assertEquals(WorkflowStepStatus.COMPLETED, result.steps.first().status)
        assertEquals(2, result.steps.first().attempts)
        // The step that never ran keeps the status its plan had.
        assertEquals(WorkflowStepStatus.PENDING, result.steps[1].status)
    }

    @Test
    fun `a session created with nothing to run fails when it cannot be read back`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Created(session(currentStep = null)) },
            fetchState = { throw DeepIDVException.network("gone") },
        )

        model.start()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.NETWORK, recorder.error().kind)
    }

    @Test
    fun `an envelope for a different step than the one on screen ends the run`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()

        model.stepCompleted(outcome(stepId = WorkflowStepId.FACE_LIVENESS))

        assertEquals(DeepIDVException.Kind.VALIDATION, recorder.error().kind)
        assertTrue(recorder.error().message.contains("unexpected"), recorder.error().message)
    }

    // MARK: unrunnable plans

    @Test
    fun `a step with no capture ui ends the run and names it`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, supportsStep = { it == WorkflowStepId.ID_VERIFICATION })
        model.start()
        advanceUntilIdle()

        model.stepCompleted(outcome(currentStep = 1))

        val error = recorder.error()
        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertTrue(error.message.contains("FACE_LIVENESS"), error.message)
    }

    @Test
    fun `an index outside the plan ends the run`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()

        model.stepCompleted(outcome(currentStep = 7))

        assertEquals(DeepIDVException.Kind.VALIDATION, recorder.error().kind)
        assertTrue(recorder.error().message.contains("7"), recorder.error().message)
    }

    // MARK: conflicts

    @Test
    fun `a conflict is resynced once and the server's step re-rendered`() = runTest {
        val recorder = RunRecorder()
        var reads = 0
        val model = model(
            recorder,
            fetchState = {
                reads++
                state(currentStep = 0, attemptsRemaining = 1)
            },
        )
        model.start()
        advanceUntilIdle()

        model.stepFailed(conflict(currentStep = 0))
        advanceUntilIdle()

        assertEquals(1, reads)
        // Same index, new generation: the step is rebuilt rather than resumed.
        assertEquals(WorkflowFlowModel.Phase.RunningStep(index = 0, generation = 2), model.phase.value)
        assertEquals(1, model.attemptsRemaining)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `a second conflict with nothing achieved in between ends the run`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, fetchState = { state(currentStep = 0) })
        model.start()
        advanceUntilIdle()

        model.stepFailed(conflict(currentStep = 0))
        advanceUntilIdle()
        model.stepFailed(conflict(currentStep = 0))
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CONFLICT, recorder.error().kind)
    }

    @Test
    fun `a step that reported in between re-arms the resync`() = runTest {
        val recorder = RunRecorder()
        var reads = 0
        val model = model(
            recorder,
            fetchState = {
                reads++
                state(currentStep = 0)
            },
        )
        model.start()
        advanceUntilIdle()

        model.stepFailed(conflict(currentStep = 0))
        advanceUntilIdle()
        model.stepCompleted(outcome(currentStep = 1))
        model.stepFailed(conflict(currentStep = 0))
        advanceUntilIdle()

        assertEquals(2, reads)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `a conflict on a session that is over ends the run immediately`() = runTest {
        val recorder = RunRecorder()
        var reads = 0
        val model = model(
            recorder,
            fetchState = {
                reads++
                state()
            },
        )
        model.start()
        advanceUntilIdle()

        model.stepFailed(conflict(currentStep = null, stepId = null))
        advanceUntilIdle()

        assertEquals(0, reads)
        assertEquals(DeepIDVException.Kind.CONFLICT, recorder.error().kind)
    }

    @Test
    fun `a resync that cannot be read ends the run with the read's error`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, fetchState = { throw DeepIDVException.notFound("no such session") })
        model.start()
        advanceUntilIdle()

        model.stepFailed(conflict(currentStep = 0))
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.NOT_FOUND, recorder.error().kind)
    }

    @Test
    fun `every other step failure ends the run as it is`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()

        model.stepFailed(DeepIDVException.cameraPermissionDenied("no camera"))

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.error().kind)
    }

    // MARK: one-shot semantics

    @Test
    fun `cancelling ends the run and shuts the step down with it`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder)
        model.start()
        advanceUntilIdle()
        var stepCancelled = false
        model.registerActiveStepCancellation { stepCancelled = true }

        model.cancel()

        assertTrue(stepCancelled)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
    }

    @Test
    fun `nothing that arrives after the result changes it`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, fetchState = { state(currentStep = null, status = SessionStatus.SUBMITTED) })
        model.start()
        advanceUntilIdle()

        model.stepCompleted(outcome(currentStep = null))
        advanceUntilIdle()
        model.stepCompleted(outcome(currentStep = null))
        model.stepFailed(DeepIDVException.network("late"))
        model.cancel()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertTrue(recorder.result!!.isSuccess)
    }

    @Test
    fun `starting twice runs the entry once`() = runTest {
        val recorder = RunRecorder()
        var attempts = 0
        val model = model(
            recorder,
            entry = {
                attempts++
                WorkflowFlowModel.Entry.Created(session())
            },
        )

        model.start()
        model.start()
        advanceUntilIdle()

        assertEquals(1, attempts)
    }

    @Test
    fun `an outcome arriving while nothing is on screen is ignored`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder)

        model.stepCompleted(outcome())
        model.stepFailed(DeepIDVException.network("nothing to fail"))

        assertEquals(0, recorder.count)
        assertNull(recorder.result)
    }
}
