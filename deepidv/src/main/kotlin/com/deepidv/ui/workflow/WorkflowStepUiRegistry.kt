package com.deepidv.ui.workflow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVException
import com.deepidv.DocumentCamera
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.StepRequirements
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowSessionFailure
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepStatus
import com.deepidv.ui.lifecycle.StepModelStore
import com.deepidv.ui.workflow.steps.CaptureSurfaces
import com.deepidv.ui.workflow.steps.FaceLivenessPlaceholderStep
import com.deepidv.ui.workflow.steps.IdVerificationWorkflowStep
import kotlinx.coroutines.CoroutineScope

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
 * One step instance's slot in the run's retained [StepModelStore].
 *
 * The step's model is built here once, with a scope that outlives the
 * composition, so a rotation mid-upload finds the same model rather than
 * starting the step (or its submission) again.
 */
internal class StepModelSlot(private val store: StepModelStore, val key: String) {

    /** The model for this step instance, built with [create] on first use. */
    fun <T : Any> obtain(create: (CoroutineScope) -> T): T = store.obtain(key, create)
}

/**
 * Everything a step flow is given, and everywhere it can report to.
 *
 * The client rather than the services behind it: `internal` does not cross a
 * Gradle module boundary, so the opt-in methods on the client are how this
 * module reaches the workflow endpoints at all.
 *
 * Every callback must reach rotation-stable objects (the retained
 * `WorkflowFlowModel`), never something owned by one composition: a step model
 * built through [stepModel] from the first context outlives that context, and
 * keeps calling what it was given.
 */
internal class WorkflowStepContext(
    val sessionId: String,
    val stepId: WorkflowStepId,
    val requirements: StepRequirements,
    val attemptsRemaining: Int?,
    val client: DeepIDVClient,
    /** The camera the document captures use: the screen's override, else the client's. */
    val documentCamera: DocumentCamera,
    /** Whether document capture opens on its framing-tips intro. */
    val showsDocumentCaptureIntro: Boolean,
    /** Where this step instance keeps its model across configuration changes. */
    val stepModel: StepModelSlot,
    /** The camera screens a step captures with. */
    val captureSurfaces: CaptureSurfaces,
    /** Hands the orchestrator a way to end this step when the run is cancelled. */
    val registerCancellation: (() -> Unit) -> Unit,
    val onStepCompleted: (WorkflowStepOutcome) -> Unit,
    val onStepFailed: (DeepIDVException) -> Unit,
)

/**
 * The UI for one workflow step type — the seam native face liveness plugs into.
 *
 * A step gets the [WorkflowStepContext]; it reads its result into an outcome with
 * `WorkflowStepOutcome.fromState` (or `WorkflowStepOutcome.from` for a
 * submission), words a failure with `WorkflowFailureCopy.failure(failure, stepId)`
 * (`WorkflowStepId.FACE_LIVENESS` for liveness), and can show its verdict on the
 * Kit's `LivenessResultScreen`.
 *
 * Its duties:
 * - register a cancellation with `context.registerCancellation`, so cancelling
 *   the run ends the step;
 * - report exactly one of `onStepCompleted` / `onStepFailed`, once;
 * - own back for as long as it is on screen (the runner leaves it alone during
 *   a step);
 * - build its model through `context.stepModel`, so a rotation resumes it.
 */
internal interface WorkflowStepFlow {

    /** The step type this flow renders. */
    val stepId: WorkflowStepId

    /** Whether [requirements] are the shape this flow can run. */
    fun accepts(requirements: StepRequirements): Boolean

    @Composable
    fun Content(context: WorkflowStepContext, modifier: Modifier)
}

/**
 * Which step types have capture UI behind them, and what that UI is.
 *
 * The other half of the step registry. Core stays lenient about a step type it
 * has never heard of so the session still decodes; here is where the run stops,
 * because a step nobody can render is a step nobody can complete.
 */
internal object WorkflowStepUiRegistry {

    /** Every step flow this SDK can render; native liveness replaces the placeholder entry. */
    val flows: List<WorkflowStepFlow> = listOf(IdVerificationWorkflowStep, FaceLivenessPlaceholderStep)

    fun supports(stepId: WorkflowStepId): Boolean = flows.any { it.stepId == stepId }

    /**
     * The flow for [stepId], or `null` when there is none — including when the
     * configuration does not match its own step type, which is as unrunnable as
     * a step type with no UI at all.
     */
    fun flowFor(stepId: WorkflowStepId, requirements: StepRequirements): WorkflowStepFlow? =
        flows.firstOrNull { it.stepId == stepId && it.accepts(requirements) }

    @Composable
    fun StepFlow(context: WorkflowStepContext, modifier: Modifier = Modifier) {
        val flow = flowFor(context.stepId, context.requirements)
        if (flow != null) {
            flow.Content(context, modifier)
        } else {
            UnrenderableStep(context)
        }
    }
}

/**
 * Ends a step no flow can render. Reported from an effect rather than inline,
 * because composition is not the place to fire a callback that ends the run.
 */
@Composable
internal fun UnrenderableStep(context: WorkflowStepContext) {
    LaunchedEffect(Unit) {
        context.onStepFailed(
            DeepIDVException.validation("This SDK cannot render workflow step '${context.stepId.value}'."),
        )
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
