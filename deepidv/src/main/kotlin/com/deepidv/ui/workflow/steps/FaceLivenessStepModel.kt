@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.workflow.steps

import com.deepidv.DeepIDVException
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessCompletePayload
import com.deepidv.LivenessSession
import com.deepidv.LivenessStartPayload
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowStepStatus
import com.deepidv.ui.workflow.RETRYABLE_STEP_ERROR_KINDS
import com.deepidv.ui.workflow.WorkflowCopy
import com.deepidv.ui.workflow.WorkflowStepOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Sequences a workflow's liveness step: mint a session, hand it to the detector,
 * ask the server what it made of the attempt.
 *
 * Knows nothing about the detector, Compose or Android — the session and the
 * verdict both arrive through suspending lambdas, and the challenge reports
 * through a single call. That is what lets the whole sequence, retries included,
 * run under a test scheduler with no camera anywhere.
 *
 * Camera permission is deliberately not this class's problem: the screen settles
 * that before it ever calls [start], because a session minted for someone who
 * then refuses the camera is a spent attempt.
 */
internal class FaceLivenessStepModel(
    private val scope: CoroutineScope,
    private val startStep: suspend () -> StepSubmissionResult<LivenessStartPayload>,
    private val completeStep: suspend () -> StepSubmissionResult<LivenessCompletePayload>,
    initialAttemptsRemaining: Int?,
    private val onCompleted: (WorkflowStepOutcome) -> Unit,
    private val onFailed: (DeepIDVException) -> Unit,
) {

    /** Where the challenge currently is. */
    sealed interface State {
        /** Nothing has started, or a retry has wound things back. */
        data object Idle : State

        /** Asking the server for a session. */
        data object Starting : State

        /** The detector is on screen and running the challenge. */
        data class Presenting(val session: LivenessSession) : State

        /** The challenge is over and the verdict is being read. */
        data object Completing : State

        /** The attempt did not land, and there is budget for another. */
        data class Retry(val message: String, val attemptsRemaining: Int?) : State

        /** The step has reported; nothing further will happen. */
        data object Finished : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var attemptsRemaining: Int? = initialAttemptsRemaining
    private var attempts = 0
    private var hasFinished = false
    private var job: Job? = null

    /** Mints a session, unless one is already on the way. */
    fun start() {
        if (hasFinished || _state.value != State.Idle) return
        _state.value = State.Starting
        job = scope.launch {
            val result = try {
                startStep()
            } catch (e: DeepIDVException) {
                handleError(e)
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handleError(asDeepIDVException(e))
                return@launch
            }
            // A session that arrives after a cancel or a retry belongs to an
            // attempt nobody is watching any more.
            if (_state.value == State.Starting) {
                _state.value = State.Presenting(result.payload.liveness)
            }
        }
    }

    /**
     * Takes the detector's outcome.
     *
     * Success here means the challenge ran, not that the person was live — the
     * detector is never told the score. [outcome]'s failure is whatever the
     * detector raised, already mapped.
     */
    fun detectorCompleted(outcome: Result<Unit>) {
        if (hasFinished || _state.value !is State.Presenting) return
        outcome.fold(
            onSuccess = { completeAttempt() },
            onFailure = { error -> handleError(asDeepIDVException(error)) },
        )
    }

    /**
     * Starts over with a session that has never been used.
     *
     * Sessions are single-use and short-lived, so there is nothing to salvage
     * from the previous attempt whether it broke down or simply decided against
     * the person.
     */
    fun retry() {
        if (hasFinished || _state.value !is State.Retry) return
        job?.cancel()
        job = null
        _state.value = State.Idle
        start()
    }

    /** Ends the step as a cancellation, which is not a failure. */
    fun cancel() {
        if (hasFinished) return
        job?.cancel()
        job = null
        fail(DeepIDVException.cancelled("Face liveness was cancelled."))
    }

    private fun completeAttempt() {
        _state.value = State.Completing
        job = scope.launch {
            val result = try {
                completeStep()
            } catch (e: DeepIDVException) {
                handleError(e)
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handleError(asDeepIDVException(e))
                return@launch
            }

            attempts += 1
            attemptsRemaining = result.attemptsRemaining
            val outcome = WorkflowStepOutcome.from(result, attempts = attempts)

            when {
                result.payload.liveness.passed ||
                    result.stepStatus == WorkflowStepStatus.COMPLETED ||
                    outcome.isTerminalRun -> settle(outcome)

                outcome.canRetry -> _state.value = State.Retry(
                    message = WorkflowCopy.STEP_RETRY,
                    attemptsRemaining = result.attemptsRemaining,
                )

                // A step that failed with no budget left is the run's outcome, not
                // an error: the server has decided, and the orchestrator is the one
                // that reports what that decision was.
                else -> settle(outcome)
            }
        }
    }

    /** Offers another go at what another go could fix, and reports the rest. */
    private fun handleError(error: DeepIDVException) {
        val remaining = attemptsRemaining
        if (error.kind in RETRYABLE_STEP_ERROR_KINDS && (remaining == null || remaining > 0)) {
            _state.value = State.Retry(message = WorkflowCopy.STEP_RETRY, attemptsRemaining = remaining)
        } else {
            fail(error)
        }
    }

    private fun settle(outcome: WorkflowStepOutcome) {
        if (hasFinished) return
        hasFinished = true
        _state.value = State.Finished
        onCompleted(outcome)
    }

    private fun fail(error: DeepIDVException) {
        if (hasFinished) return
        hasFinished = true
        _state.value = State.Finished
        onFailed(error)
    }

    /**
     * Everything the orchestrator sees is a [DeepIDVException], so anything the
     * detector or the transport raised that is not one already is wrapped rather
     * than passed through and breaking that promise.
     */
    private fun asDeepIDVException(error: Throwable): DeepIDVException =
        error as? DeepIDVException
            ?: DeepIDVException.captureFailed("Face liveness failed unexpectedly.", error)
}
