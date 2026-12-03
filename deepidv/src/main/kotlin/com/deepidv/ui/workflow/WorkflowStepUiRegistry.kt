package com.deepidv.ui.workflow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVException
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.StepRequirements
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowSessionFailure
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepStatus
import com.deepidv.ui.workflow.steps.FaceLivenessStepPlaceholder
import com.deepidv.ui.workflow.steps.IdVerificationStepFlow

/**
 * What a step reports back when it is done with itself.
 *
 * This is the step envelope plus one thing the server does not track: how many
 * submissions this screen made. That count only feeds the fallback result, for
 * the case where the run cannot be confirmed by a final read.
 */
internal data class WorkflowStepOutcome(
    val stepId: WorkflowStepId,
    val stepStatus: WorkflowStepStatus,
    val failure: WorkflowFailure?,
    val currentStep: Int?,
    val attemptsRemaining: Int?,
    val sessionStatus: SessionStatus,
    val sessionProgress: SessionProgress,
    val attempts: Int = 0,
    val sessionFailure: WorkflowSessionFailure? = null,
) {

    /** Whether the run itself is over, whatever this step's own status says. */
    val isTerminalRun: Boolean
        get() = isRunTerminal(currentStep, sessionStatus, sessionProgress)

    /**
     * Whether another try is worth offering.
     *
     * The budget is the server's and is read rather than counted: a step that has
     * resolved either way is done, and one whose remaining attempts have run out
     * cannot be submitted again no matter what the screen offers.
     */
    val canRetry: Boolean
        get() = !isTerminalRun &&
            stepStatus != WorkflowStepStatus.COMPLETED &&
            stepStatus != WorkflowStepStatus.FAILED &&
            (attemptsRemaining == null || attemptsRemaining > 0)

    companion object {
        fun <Payload> from(
            result: StepSubmissionResult<Payload>,
            attempts: Int = 0,
        ): WorkflowStepOutcome = WorkflowStepOutcome(
            stepId = result.stepId,
            stepStatus = result.stepStatus,
            failure = result.failure,
            currentStep = result.currentStep,
            attemptsRemaining = result.attemptsRemaining,
            sessionStatus = result.sessionStatus,
            sessionProgress = result.sessionProgress,
            attempts = attempts,
            sessionFailure = result.sessionFailure,
        )

        /**
         * The outcome a state read gives [stepId]: the step's own status, failure
         * and attempts, and the run's position from the rest of the read. `null`
         * when the run has no such step.
         */
        fun fromState(stepId: WorkflowStepId, state: WorkflowExecutionState): WorkflowStepOutcome? {
            val step = state.steps.firstOrNull { it.stepId == stepId } ?: return null
            return WorkflowStepOutcome(
                stepId = step.stepId,
                stepStatus = step.status,
                failure = step.failure,
                currentStep = state.currentStep,
                attemptsRemaining = state.attemptsRemaining,
                sessionStatus = state.status,
                sessionProgress = state.sessionProgress,
                attempts = step.attempts,
                sessionFailure = state.sessionFailure,
            )
        }
    }
}

/**
 * Everything a step flow is given, and everywhere it can report to.
 *
 * The client rather than the services behind it: `internal` does not cross a
 * Gradle module boundary, so the opt-in methods on the client are how this
 * module reaches the workflow endpoints at all.
 */
internal class WorkflowStepContext(
    val sessionId: String,
    val stepId: WorkflowStepId,
    val requirements: StepRequirements,
    val attemptsRemaining: Int?,
    val client: DeepIDVClient,
    /** Hands the orchestrator a way to end this step when the run is cancelled. */
    val registerCancellation: (() -> Unit) -> Unit,
    val onStepCompleted: (WorkflowStepOutcome) -> Unit,
    val onStepFailed: (DeepIDVException) -> Unit,
)

/**
 * Which step types have capture UI behind them, and what that UI is.
 *
 * The other half of the step registry. Core stays lenient about a step type it
 * has never heard of so the session still decodes; here is where the run stops,
 * because a step nobody can render is a step nobody can complete.
 */
internal object WorkflowStepUiRegistry {

    fun supports(stepId: WorkflowStepId): Boolean =
        stepId == WorkflowStepId.ID_VERIFICATION || stepId == WorkflowStepId.FACE_LIVENESS

    @Composable
    fun StepFlow(context: WorkflowStepContext) {
        val requirements = context.requirements
        when {
            context.stepId == WorkflowStepId.ID_VERIFICATION &&
                requirements is StepRequirements.IdVerification ->
                IdVerificationStepFlow(context = context, requirements = requirements)

            // Ends the step with a validation failure until native liveness
            // replaces it.
            context.stepId == WorkflowStepId.FACE_LIVENESS ->
                FaceLivenessStepPlaceholder(context = context)

            // A configuration that does not match its own step type is as
            // unrunnable as a step type with no UI at all. Reported from an
            // effect rather than inline, because composition is not the place to
            // fire a callback that ends the run.
            else -> LaunchedEffect(Unit) {
                context.onStepFailed(
                    DeepIDVException.validation(
                        "This SDK cannot run workflow step '${context.stepId.value}'.",
                    ),
                )
            }
        }
    }
}

/**
 * Whether a run has finished, judged the same way on a state read and on a step
 * submission — both carry the three fields the answer depends on.
 *
 * Any one of them is enough: no current step means nothing is left to run, and
 * the session's own status or progress can end a run the step plan alone would
 * not have.
 */
internal fun isRunTerminal(
    currentStep: Int?,
    sessionStatus: SessionStatus,
    sessionProgress: SessionProgress,
): Boolean = currentStep == null ||
    sessionProgress == SessionProgress.COMPLETED ||
    sessionStatus in TERMINAL_SESSION_STATUSES

private val TERMINAL_SESSION_STATUSES: Set<SessionStatus> = setOf(
    SessionStatus.SUBMITTED,
    SessionStatus.FAILED,
    SessionStatus.COMPLETED,
    SessionStatus.EXPIRED,
    SessionStatus.VERIFIED,
    SessionStatus.REJECTED,
)

/**
 * The failures a step can offer to go again from.
 *
 * Everything else — a rejected request, a missing session, a conflict, a refused
 * camera — would fail identically on a second try, so it goes to the orchestrator
 * instead of being dressed up as something the person can act on.
 */
internal val RETRYABLE_STEP_ERROR_KINDS: Set<DeepIDVException.Kind> = setOf(
    DeepIDVException.Kind.NETWORK,
    DeepIDVException.Kind.TIMEOUT,
    DeepIDVException.Kind.RATE_LIMIT,
    DeepIDVException.Kind.SERVICE_UNAVAILABLE,
    DeepIDVException.Kind.API,
    DeepIDVException.Kind.CAPTURE_FAILED,
)
