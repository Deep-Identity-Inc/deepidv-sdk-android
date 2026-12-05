package com.deepidv.ui.workflow

import com.deepidv.ApiErrorCode
import com.deepidv.ConflictInfo
import com.deepidv.DeepIDVException
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowSessionFailure
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepStatus
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class WorkflowFlowModelTest {

    private fun TestScope.model(
        recorder: RunRecorder,
        entry: suspend () -> WorkflowFlowModel.Entry = { WorkflowFlowModel.Entry.Created(session()) },
        fetchState: suspend (String) -> WorkflowExecutionState = { state(currentStep = null) },
        supportsStep: (WorkflowStepId) -> Boolean = { true },
        showsCompletion: Boolean = false,
    ) = WorkflowFlowModel(
        scope = this,
        entry = entry,
        fetchState = fetchState,
        supportsStep = supportsStep,
        showsCompletion = showsCompletion,
        onResult = recorder.record,
    )

    private val documentFailure = WorkflowFailure(
        code = WorkflowFailure.Code.ID_TEXT_NOT_READABLE,
        category = WorkflowFailure.Category.DOCUMENT,
        userAction = WorkflowFailure.UserAction.RETAKE_DOCUMENT,
        isRetryable = false,
        message = "ID text not readable",
    )

    private val exhaustedSessionFailure = WorkflowSessionFailure(
        code = WorkflowSessionFailure.Code.ATTEMPTS_EXHAUSTED,
        stepId = WorkflowStepId.ID_VERIFICATION,
        failure = documentFailure,
    )

    private fun singleIdSession() = session(steps = listOf(plan()))

    /** A run whose ID step is done and whose liveness step is current. */
    private fun midRunState(
        livenessStatus: WorkflowStepStatus = WorkflowStepStatus.PENDING,
        livenessAttempts: Int = 0,
        livenessFailure: WorkflowFailure? = null,
        attemptsRemaining: Int? = 2,
    ) = state(
        currentStep = 1,
        attemptsRemaining = attemptsRemaining,
        steps = listOf(
            stepState(WorkflowStepId.ID_VERIFICATION, WorkflowStepStatus.COMPLETED, attempts = 2),
            stepState(WorkflowStepId.FACE_LIVENESS, livenessStatus, livenessAttempts, livenessFailure),
        ),
    )

    /** The server's account of a two-step run that has been submitted. */
    private fun submittedState(status: SessionStatus = SessionStatus.SUBMITTED) = state(
        currentStep = null,
        status = status,
        sessionProgress = SessionProgress.COMPLETED,
        steps = listOf(
            stepState(WorkflowStepId.ID_VERIFICATION, WorkflowStepStatus.COMPLETED, attempts = 1),
            stepState(WorkflowStepId.FACE_LIVENESS, WorkflowStepStatus.COMPLETED, attempts = 1),
        ),
    )

    private fun TestScope.runToSubmitted(
        recorder: RunRecorder,
        showsCompletion: Boolean,
        status: SessionStatus = SessionStatus.SUBMITTED,
    ): WorkflowFlowModel {
        val model = model(
            recorder,
            showsCompletion = showsCompletion,
            entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) },
            fetchState = { submittedState(status) },
        )
        model.start()
        advanceUntilIdle()
        model.stepCompleted(
            outcome(
                currentStep = null,
                attemptsRemaining = 2,
                sessionStatus = status,
                sessionProgress = SessionProgress.COMPLETED,
            ),
        )
        advanceUntilIdle()
        return model
    }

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
    fun `a conflict on a session that is over goes to the error screen without a resync`() = runTest {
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
        assertEquals(0, recorder.count)
        assertFalse(model.canRetryStepError)

        model.dismissStepError()

        assertEquals(1, recorder.count)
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

    // MARK: step errors

    @Test
    fun `a fatal step error shows the error screen and reports once on close`() = runTest {
        val recorder = RunRecorder()
        var reads = 0
        val model = model(recorder, fetchState = { reads++; state(currentStep = null) })
        val error = DeepIDVException.validation("Bad upload", apiCode = ApiErrorCode.INVALID_MEDIA)
        model.start()
        advanceUntilIdle()

        model.stepFailed(error)

        assertEquals(WorkflowFlowModel.Phase.StepError(error), model.phase.value)
        assertFalse(model.canRetryStepError)
        assertEquals(0, recorder.count)

        // The retry the screen does not offer is refused outright.
        model.retryAfterStepError()
        advanceUntilIdle()
        assertEquals(0, reads)
        assertEquals(WorkflowFlowModel.Phase.StepError(error), model.phase.value)

        model.dismissStepError()
        model.dismissStepError()
        model.cancel()

        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
        assertEquals(1, recorder.count)
        assertSame(error, recorder.error())
    }

    @Test
    fun `a step cancellation still ends the run immediately`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) })
        model.start()
        advanceUntilIdle()

        model.stepFailed(DeepIDVException.cancelled("Identity verification was cancelled."))

        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `only transient step errors offer try again`() = runTest {
        listOf(
            DeepIDVException.network("offline") to true,
            DeepIDVException.timeout("slow") to true,
            DeepIDVException.rateLimit("busy") to true,
            DeepIDVException.serviceUnavailable("down") to true,
            DeepIDVException.api("Bad Gateway", status = 502) to true,
            DeepIDVException.api("Teapot", status = 418) to false,
            DeepIDVException.validation("bad") to false,
            DeepIDVException.authentication("nope", apiKey = "k") to false,
            DeepIDVException.captureFailed("camera") to false,
            DeepIDVException.cameraPermissionDenied("denied") to false,
            DeepIDVException.notFound("gone") to false,
        ).forEach { (error, expected) ->
            val recorder = RunRecorder()
            val model = model(recorder, entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) })
            model.start()
            advanceUntilIdle()

            model.stepFailed(error)

            assertEquals(WorkflowFlowModel.Phase.StepError(error), model.phase.value)
            assertEquals(expected, model.canRetryStepError, error.kind.name)
            assertEquals(0, recorder.count)
        }
    }

    @Test
    fun `try again after a transient step error renders the server's current step`() = runTest {
        val recorder = RunRecorder()
        var reads = 0
        val model = model(
            recorder,
            fetchState = {
                reads++
                midRunState(attemptsRemaining = 1)
            },
        )
        model.start()
        advanceUntilIdle()
        val generation = assertIs<WorkflowFlowModel.Phase.RunningStep>(model.phase.value).generation
        model.stepFailed(DeepIDVException.network("offline"))
        assertTrue(model.canRetryStepError)

        model.retryAfterStepError()
        assertEquals(WorkflowFlowModel.Phase.Resyncing, model.phase.value)
        advanceUntilIdle()

        // The server had already moved on to the next step.
        assertEquals(1, reads)
        val running = assertIs<WorkflowFlowModel.Phase.RunningStep>(model.phase.value)
        assertEquals(1, running.index)
        assertTrue(running.generation > generation)
        assertEquals(1, model.attemptsRemaining)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `try again into a terminal state finalizes`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) },
            fetchState = { submittedState() },
        )
        model.start()
        advanceUntilIdle()

        model.stepFailed(DeepIDVException.timeout("slow"))
        model.retryAfterStepError()
        advanceUntilIdle()

        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
        assertEquals(1, recorder.count)
        assertEquals(SessionStatus.SUBMITTED, recorder.success().sessionStatus)
    }

    @Test
    fun `a failed try again returns to the error screen with the new error`() = runTest {
        val down = DeepIDVException.serviceUnavailable("down")
        val revoked = DeepIDVException.authentication("revoked", apiKey = "k")
        val recorder = RunRecorder()
        var reads = 0
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) },
            fetchState = {
                reads++
                throw if (reads == 1) down else revoked
            },
        )
        model.start()
        advanceUntilIdle()
        model.stepFailed(DeepIDVException.network("offline"))

        model.retryAfterStepError()
        advanceUntilIdle()
        assertEquals(WorkflowFlowModel.Phase.StepError(down), model.phase.value)
        assertTrue(model.canRetryStepError)

        model.retryAfterStepError()
        advanceUntilIdle()
        assertEquals(WorkflowFlowModel.Phase.StepError(revoked), model.phase.value)
        assertFalse(model.canRetryStepError)
        assertEquals(0, recorder.count)

        model.dismissStepError()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.AUTHENTICATION, recorder.error().kind)
    }

    @Test
    fun `cancelling on the error screen reports cancelled once`() = runTest {
        val recorder = RunRecorder()
        val model = model(recorder, entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) })
        model.start()
        advanceUntilIdle()

        model.stepFailed(DeepIDVException.validation("bad"))
        model.cancel()
        model.dismissStepError()
        model.cancel()

        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `tapping try again twice reads the state once`() = runTest {
        val recorder = RunRecorder()
        val read = CompletableDeferred<WorkflowExecutionState>()
        var reads = 0
        val model = model(
            recorder,
            fetchState = {
                reads++
                read.await()
            },
        )
        model.start()
        advanceUntilIdle()
        model.stepFailed(DeepIDVException.network("offline"))

        model.retryAfterStepError()
        model.retryAfterStepError()
        advanceUntilIdle()

        assertEquals(1, reads)
        read.complete(midRunState())
        advanceUntilIdle()
        assertEquals(1, assertIs<WorkflowFlowModel.Phase.RunningStep>(model.phase.value).index)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `cancelling during a try-again read reports cancelled once and never applies the read`() = runTest {
        val recorder = RunRecorder()
        val read = CompletableDeferred<WorkflowExecutionState>()
        val model = model(
            recorder,
            // The read answers even once cancelled, so it is the model's own
            // guard, not the cancellation, that keeps it from being applied.
            fetchState = { withContext(NonCancellable) { read.await() } },
        )
        model.start()
        advanceUntilIdle()
        model.stepFailed(DeepIDVException.network("offline"))
        model.retryAfterStepError()
        advanceUntilIdle()
        assertEquals(WorkflowFlowModel.Phase.Resyncing, model.phase.value)

        model.cancel()
        read.complete(midRunState(attemptsRemaining = 1))
        advanceUntilIdle()

        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
        // The read's attempt budget never reached the model.
        assertNull(model.attemptsRemaining)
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

    @Test
    fun `cancellation during the final read wins exactly once`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) },
            fetchState = { awaitCancellation() },
        )
        model.start()
        advanceUntilIdle()

        model.stepCompleted(
            outcome(
                currentStep = null,
                attemptsRemaining = 1,
                sessionStatus = SessionStatus.SUBMITTED,
                sessionProgress = SessionProgress.COMPLETED,
            ),
        )
        advanceUntilIdle()
        model.cancel()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `the fallback keeps attempts confirmed during a conflict resync`() = runTest {
        val resynced = state(
            currentStep = 0,
            attemptsRemaining = 1,
            steps = listOf(
                stepState(
                    WorkflowStepId.ID_VERIFICATION,
                    WorkflowStepStatus.IN_PROGRESS,
                    attempts = 1,
                    failure = documentFailure,
                ),
            ),
        )
        val recorder = RunRecorder()
        var reads = 0
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) },
            fetchState = {
                reads++
                if (reads == 1) resynced else throw DeepIDVException.network("offline")
            },
        )
        model.start()
        advanceUntilIdle()

        model.stepFailed(conflict(currentStep = 0))
        advanceUntilIdle()
        model.stepCompleted(
            outcome(
                currentStep = null,
                attemptsRemaining = 1,
                sessionStatus = SessionStatus.SUBMITTED,
                sessionProgress = SessionProgress.COMPLETED,
                attempts = 1,
            ),
        )
        advanceUntilIdle()

        assertEquals(2, reads)
        assertEquals(2, recorder.success().steps.first().attempts)
    }

    // MARK: session failure on results

    @Test
    fun `an exhausted run result carries the session failure`() = runTest {
        val failedState = state(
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
            ),
            sessionFailure = exhaustedSessionFailure,
        )
        val recorder = RunRecorder()
        // A failed session never shows the thank-you screen.
        val model = model(
            recorder,
            showsCompletion = true,
            entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) },
            fetchState = { failedState },
        )
        model.start()
        advanceUntilIdle()

        model.stepCompleted(
            outcome(
                stepStatus = WorkflowStepStatus.FAILED,
                failure = documentFailure,
                sessionFailure = exhaustedSessionFailure,
                currentStep = null,
                attemptsRemaining = 0,
                sessionStatus = SessionStatus.FAILED,
                sessionProgress = SessionProgress.COMPLETED,
                attempts = 3,
            ),
        )
        advanceUntilIdle()

        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
        assertEquals(1, recorder.count)
        val result = recorder.success()
        assertEquals(exhaustedSessionFailure, result.sessionFailure)
        assertEquals(WorkflowSessionFailure.Code.ATTEMPTS_EXHAUSTED, result.sessionFailure?.code)
        assertEquals(WorkflowStepId.ID_VERIFICATION, result.sessionFailure?.stepId)
        assertEquals(documentFailure, result.sessionFailure?.failure)
        assertEquals(documentFailure, result.steps.first().failure)
    }

    @Test
    fun `the fallback result passes the session failure through from the last outcome`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Created(singleIdSession()) },
            fetchState = { throw DeepIDVException.network("offline") },
        )
        model.start()
        advanceUntilIdle()

        model.stepCompleted(
            outcome(
                stepStatus = WorkflowStepStatus.FAILED,
                failure = documentFailure,
                sessionFailure = exhaustedSessionFailure,
                currentStep = null,
                attemptsRemaining = 0,
                sessionStatus = SessionStatus.FAILED,
                sessionProgress = SessionProgress.COMPLETED,
                attempts = 3,
            ),
        )
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(exhaustedSessionFailure, recorder.success().sessionFailure)
        assertEquals(documentFailure, recorder.success().steps.first().failure)
    }

    // MARK: resume

    @Test
    fun `a resumed run starts at the server's current step with the server's attempts`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            entry = {
                WorkflowFlowModel.Entry.Resumed(
                    midRunState(
                        livenessStatus = WorkflowStepStatus.IN_PROGRESS,
                        livenessAttempts = 1,
                        livenessFailure = WorkflowFailure(
                            code = WorkflowFailure.Code.LIVENESS_FAILED,
                            category = WorkflowFailure.Category.LIVENESS,
                            userAction = WorkflowFailure.UserAction.RETRY_LIVENESS,
                            isRetryable = true,
                            message = "Liveness check failed",
                        ),
                        attemptsRemaining = 1,
                    ),
                )
            },
            fetchState = { submittedState() },
        )

        model.start()
        advanceUntilIdle()

        // An in-progress step with a stored failure renders as a fresh step, not
        // as a retry screen.
        assertEquals(WorkflowFlowModel.Phase.RunningStep(index = 1, generation = 1), model.phase.value)
        assertEquals("sess-1", model.sessionId)
        assertEquals(WorkflowStepId.FACE_LIVENESS, model.currentStepPlan?.stepId)
        assertEquals(1, model.attemptsRemaining)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `a resumed run's result includes steps completed before the resume`() = runTest {
        // The final read fails, so the result is assembled from what the run saw.
        val recorder = RunRecorder()
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Resumed(midRunState()) },
            fetchState = { throw DeepIDVException.network("offline") },
        )
        model.start()
        advanceUntilIdle()

        model.stepCompleted(
            outcome(
                stepId = WorkflowStepId.FACE_LIVENESS,
                currentStep = null,
                attemptsRemaining = 2,
                sessionStatus = SessionStatus.SUBMITTED,
                sessionProgress = SessionProgress.COMPLETED,
                attempts = 1,
            ),
        )
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        val result = recorder.success()
        assertEquals(SessionStatus.SUBMITTED, result.sessionStatus)
        assertEquals(
            listOf(WorkflowStepId.ID_VERIFICATION, WorkflowStepId.FACE_LIVENESS),
            result.steps.map { it.stepId },
        )
        assertEquals(
            listOf(WorkflowStepStatus.COMPLETED, WorkflowStepStatus.COMPLETED),
            result.steps.map { it.status },
        )
        assertEquals(2, result.steps.first().attempts)
    }

    @Test
    fun `a resumed run completes with the final server state`() = runTest {
        val recorder = RunRecorder()
        var reads = 0
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Resumed(midRunState()) },
            fetchState = {
                reads++
                submittedState()
            },
        )
        model.start()
        advanceUntilIdle()

        model.stepCompleted(
            outcome(
                stepId = WorkflowStepId.FACE_LIVENESS,
                currentStep = null,
                attemptsRemaining = 2,
                sessionStatus = SessionStatus.SUBMITTED,
                sessionProgress = SessionProgress.COMPLETED,
                attempts = 1,
            ),
        )
        advanceUntilIdle()

        assertEquals(1, reads)
        assertEquals(2, recorder.success().steps.size)
        assertEquals(SessionStatus.SUBMITTED, recorder.success().sessionStatus)
    }

    @Test
    fun `resuming a terminal session lands on the entry error with no retry`() = runTest {
        val terminal = DeepIDVException.conflict(
            "The session has already finished and cannot be resumed.",
            info = ConflictInfo(),
            apiCode = ApiErrorCode.SESSION_TERMINAL,
        )
        val recorder = RunRecorder()
        var calls = 0
        val model = model(
            recorder,
            entry = {
                calls++
                throw terminal
            },
        )

        model.start()
        advanceUntilIdle()

        assertEquals(WorkflowFlowModel.Phase.Failed(terminal), model.phase.value)
        assertFalse(model.canRetryEntry)

        model.retryEntry()
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(0, recorder.count)

        model.dismissFailure()

        assertEquals(1, recorder.count)
        assertSame(terminal, recorder.error())
    }

    @Test
    fun `a transient resume failure retries the resume call`() = runTest {
        val recorder = RunRecorder()
        var calls = 0
        val model = model(
            recorder,
            entry = {
                calls++
                if (calls == 1) throw DeepIDVException.network("offline")
                WorkflowFlowModel.Entry.Resumed(midRunState())
            },
        )

        model.start()
        advanceUntilIdle()
        assertTrue(model.canRetryEntry)

        model.retryEntry()
        advanceUntilIdle()

        assertEquals(2, calls)
        assertEquals(1, assertIs<WorkflowFlowModel.Phase.RunningStep>(model.phase.value).index)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `a resumed run with an unsupported current step fails fast`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Resumed(midRunState()) },
            supportsStep = { it == WorkflowStepId.ID_VERIFICATION },
        )

        model.start()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.VALIDATION, recorder.error().kind)
    }

    @Test
    fun `a conflict during a resumed run uses the existing resync`() = runTest {
        val recorder = RunRecorder()
        var reads = 0
        val model = model(
            recorder,
            entry = { WorkflowFlowModel.Entry.Resumed(state(currentStep = 0)) },
            fetchState = {
                reads++
                midRunState()
            },
        )
        model.start()
        advanceUntilIdle()
        assertEquals(0, assertIs<WorkflowFlowModel.Phase.RunningStep>(model.phase.value).index)

        model.stepFailed(conflict(currentStep = 1, stepId = "FACE_LIVENESS"))
        advanceUntilIdle()

        assertEquals(1, reads)
        assertEquals(1, assertIs<WorkflowFlowModel.Phase.RunningStep>(model.phase.value).index)
        assertEquals(0, recorder.count)
    }

    // MARK: thank-you screen

    @Test
    fun `a submitted run shows the thank-you screen before reporting`() = runTest {
        val recorder = RunRecorder()
        val model = model(
            recorder,
            showsCompletion = true,
            entry = { WorkflowFlowModel.Entry.Created(session(steps = listOf(plan()))) },
            fetchState = {
                state(
                    currentStep = null,
                    status = SessionStatus.SUBMITTED,
                    sessionProgress = SessionProgress.COMPLETED,
                    steps = listOf(stepState(status = WorkflowStepStatus.COMPLETED)),
                )
            },
        )
        model.start()
        advanceUntilIdle()

        model.stepCompleted(
            outcome(
                currentStep = null,
                sessionStatus = SessionStatus.SUBMITTED,
                sessionProgress = SessionProgress.COMPLETED,
            ),
        )
        advanceUntilIdle()

        assertEquals("sess-1", assertIs<WorkflowFlowModel.Phase.Complete>(model.phase.value).run.sessionId)
        assertEquals(0, recorder.count, "the result waits for the screen to close")

        model.completionDismissed()
        model.completionDismissed()

        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
        assertEquals(1, recorder.count, "reported once")
        assertEquals("sess-1", recorder.success().sessionId)
    }

    @Test
    fun `a declined run ends on the same thank-you`() = runTest {
        // The screen never gives the decision away; the host gets it in the result.
        val recorder = RunRecorder()
        val model = runToSubmitted(recorder, showsCompletion = true, status = SessionStatus.REJECTED)
        assertIs<WorkflowFlowModel.Phase.Complete>(model.phase.value)

        model.completionDismissed()

        assertEquals(1, recorder.count)
        assertEquals(SessionStatus.REJECTED, recorder.success().sessionStatus)
    }

    @Test
    fun `leaving the thank-you screen still reports the run`() = runTest {
        val recorder = RunRecorder()
        val model = runToSubmitted(recorder, showsCompletion = true)

        model.cancel() // the host dismissed the screen

        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
        assertEquals(1, recorder.count)
        assertEquals("sess-1", recorder.success().sessionId, "a success, not a cancel")
    }

    @Test
    fun `without the thank-you screen the run reports at once`() = runTest {
        val recorder = RunRecorder()
        val model = runToSubmitted(recorder, showsCompletion = false)

        assertEquals(WorkflowFlowModel.Phase.Finished, model.phase.value)
        assertEquals(1, recorder.count)
    }
}
