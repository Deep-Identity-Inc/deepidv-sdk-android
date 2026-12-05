package com.deepidv.ui.workflow.steps

import com.deepidv.ApiErrorCode
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepStatus
import com.deepidv.ui.liveness.CameraAuthorizerRelay
import com.deepidv.ui.liveness.CustomFaceLivenessModel
import com.deepidv.ui.workflow.FailureCopy
import com.deepidv.ui.workflow.WorkflowFailureCopy
import com.deepidv.ui.workflow.WorkflowStepOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The errors an attempt can end in that the liveness screen retries itself:
 * transport and server trouble, and a capture that produced nothing usable. No
 * server attempt is consumed until frames are scored, so these never end the step
 * while there is budget left.
 */
internal val LIVENESS_RETRYABLE_KINDS: Set<DeepIDVException.Kind> = setOf(
    DeepIDVException.Kind.NETWORK,
    DeepIDVException.Kind.TIMEOUT,
    DeepIDVException.Kind.RATE_LIMIT,
    DeepIDVException.Kind.SERVICE_UNAVAILABLE,
    DeepIDVException.Kind.API,
    DeepIDVException.Kind.CAPTURE_FAILED,
)

/**
 * Bridges the custom liveness attempt into the workflow runner. Ported line for
 * line from iOS `CustomFaceLivenessStepFlowModel`.
 *
 * The attempt model drives the step endpoint and reports one
 * [FaceLivenessResult] per attempt, but that result carries no step envelope.
 * This model re-reads the run's state after each scored attempt and turns it into
 * the [WorkflowStepOutcome] the runner expects, through
 * [WorkflowStepOutcome.fromState].
 *
 * It reports exactly one of [onStepCompleted] / [onStepFailed], once. Nothing
 * fires after that, and a state read that returns after [cancel] is ignored.
 */
internal class CustomFaceLivenessStepModel(
    private val stepId: WorkflowStepId = WorkflowStepId.FACE_LIVENESS,
    attemptsRemaining: Int?,
    private val fetchState: suspend () -> WorkflowExecutionState,
    private val scope: CoroutineScope,
    private val onStepCompleted: (WorkflowStepOutcome) -> Unit,
    private val onStepFailed: (DeepIDVException) -> Unit,
) {

    enum class State {
        /** The attempt screen owns the screen: capturing, uploading, or offering its own Try again. */
        RUNNING,

        /** Reading the run's state after an attempt was scored. */
        SYNCING,

        /** The step has reported. */
        FINISHED,
    }

    private val _state = MutableStateFlow(State.RUNNING)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _retryCopy = MutableStateFlow<FailureCopy?>(null)

    /**
     * Why the last attempt failed, as applicant copy for the attempt's retry
     * screen. `null` until an attempt fails with budget left.
     */
    val retryCopy: StateFlow<FailureCopy?> = _retryCopy.asStateFlow()

    /** The run's remaining attempts as last read from the server. */
    var attemptsRemaining: Int? = attemptsRemaining
        private set

    private var job: Job? = null
    private var hasCompleted = false

    /**
     * One attempt ended. A scored result (passed or not) is reconciled against
     * the server's state; an error either stays on the attempt screen for its own
     * retry or ends the step.
     */
    fun attemptFinished(result: Result<FaceLivenessResult>) {
        if (hasCompleted || _state.value != State.RUNNING) return
        result.fold(
            onSuccess = { reconcile(it.passed) },
            onFailure = { handle(it as? DeepIDVException ?: DeepIDVException.network(UNEXPECTED_FAILURE, it)) },
        )
    }

    /** Ends the step as a cancellation, unless it has already reported. */
    fun cancel() {
        if (hasCompleted) return
        fail(DeepIDVException.cancelled("Face liveness was cancelled."))
    }

    /**
     * The person dismissed the attempt's error screen: ends the step with that
     * [error] rather than as a cancellation, so the host learns what went wrong.
     */
    fun dismissError(error: DeepIDVException) {
        if (hasCompleted) return
        fail(error)
    }

    private fun reconcile(passed: Boolean) {
        _state.value = State.SYNCING
        job = scope.launch {
            val execution = try {
                fetchState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: DeepIDVException) {
                fail(e)
                return@launch
            } catch (e: Throwable) {
                fail(DeepIDVException.network(UNEXPECTED_FAILURE, e))
                return@launch
            }
            if (hasCompleted) return@launch

            val outcome = WorkflowStepOutcome.fromState(stepId, execution)
            if (outcome == null) {
                fail(DeepIDVException.validation("Workflow state has no '${stepId.value}' step."))
                return@launch
            }
            attemptsRemaining = outcome.attemptsRemaining
            when {
                passed ||
                    outcome.stepStatus == WorkflowStepStatus.COMPLETED ||
                    outcome.stepStatus == WorkflowStepStatus.FAILED ||
                    outcome.isTerminalRun -> complete(outcome)

                outcome.canRetry -> {
                    // Not live, budget left: the attempt screen is already
                    // offering its own Try again, so hand the screen back to it.
                    _retryCopy.value = WorkflowFailureCopy.failure(outcome.failure, stepId)
                    _state.value = State.RUNNING
                }

                else -> complete(outcome)
            }
        }
    }

    /**
     * Transient failures stay on the attempt screen, which offers its own retry.
     * Anything else (permission, cancellation, authentication, any other
     * conflict) ends the step.
     */
    private fun handle(error: DeepIDVException) {
        val hasAttempts = attemptsRemaining.let { it == null || it > 0 }
        if (isRetryable(error) && hasAttempts) return
        fail(error)
    }

    private fun complete(outcome: WorkflowStepOutcome) {
        if (hasCompleted) return
        hasCompleted = true
        _state.value = State.FINISHED
        onStepCompleted(outcome)
    }

    private fun fail(error: DeepIDVException) {
        if (hasCompleted) return
        hasCompleted = true
        job?.cancel()
        job = null
        _state.value = State.FINISHED
        onStepFailed(error)
    }

    private companion object {
        const val UNEXPECTED_FAILURE = "Face liveness failed unexpectedly."

        /**
         * Frames that did not all reach storage consumed no attempt, so the
         * attempt screen's retry captures and uploads again.
         */
        fun isRetryable(error: DeepIDVException): Boolean =
            error.apiCode == ApiErrorCode.LIVENESS_UPLOAD_INCOMPLETE || error.kind in LIVENESS_RETRYABLE_KINDS
    }
}

/** What back does on the liveness step. */
internal enum class LivenessStepBack {
    /** Back ends the step as a cancellation. */
    CANCEL,

    /** Back dismisses the attempt's error screen, ending the step with that error. */
    REPORT_ERROR,

    /** The attempt screen owns back (an attempt is in progress), or the step has reported. */
    NOT_OURS,
}

/**
 * What back does while the step is in [step] and the attempt in [attempt].
 *
 * While an attempt is in progress, the attempt screen's own back handler cancels
 * the step. On the result screen and while syncing, back cancels. On an error
 * screen it acts as dismissing that error, so the host gets the real error
 * rather than `CANCELLED` (Phase 3's amended Decision 6).
 */
internal fun livenessStepBack(
    step: CustomFaceLivenessStepModel.State,
    attempt: CustomFaceLivenessModel.State,
): LivenessStepBack = when {
    step == CustomFaceLivenessStepModel.State.FINISHED -> LivenessStepBack.NOT_OURS
    step == CustomFaceLivenessStepModel.State.SYNCING -> LivenessStepBack.CANCEL
    attempt.ownsBack -> LivenessStepBack.NOT_OURS
    attempt is CustomFaceLivenessModel.State.Failed -> LivenessStepBack.REPORT_ERROR
    else -> LivenessStepBack.CANCEL
}

/**
 * The step model and its attempt model, built together and kept as one object
 * in the step's model slot, so a rotation mid-upload finds both rather than
 * creating a second session or uploading twice.
 *
 * The attempt reports into [step] (`onResult = step::attemptFinished`).
 * [authorizer] is the relay the attempt asks for camera access through; each
 * composition points it at its own launcher.
 */
internal class CustomFaceLivenessStepModels(
    val step: CustomFaceLivenessStepModel,
    val attempt: CustomFaceLivenessModel,
    val authorizer: CameraAuthorizerRelay = CameraAuthorizerRelay(),
) {

    /**
     * Ends the step, then stops the attempt without it reporting. As on iOS,
     * Cancel ends the step even while the attempt screen shows a result.
     */
    fun cancel() {
        step.cancel()
        attempt.abandon()
    }

    /**
     * The person closed the attempt's error screen (its Cancel button, or back):
     * ends the step with that error rather than as a cancellation, so the host
     * learns what went wrong, then stops the attempt without it reporting. Only
     * while the attempt shows an error.
     */
    fun dismissError() {
        val failed = attempt.state.value as? CustomFaceLivenessModel.State.Failed ?: return
        step.dismissError(failed.error)
        attempt.abandon()
    }

    /** Handles back as [livenessStepBack] says. */
    fun back() {
        when (livenessStepBack(step.state.value, attempt.state.value)) {
            LivenessStepBack.CANCEL -> cancel()
            LivenessStepBack.REPORT_ERROR -> dismissError()
            LivenessStepBack.NOT_OURS -> Unit
        }
    }
}
