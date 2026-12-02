@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.workflow

import com.deepidv.DeepIDVException
import com.deepidv.InternalDeepIDVApi
import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowRunResult
import com.deepidv.WorkflowSession
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Runs a workflow by doing what the server says next.
 *
 * There is no client-side itinerary. Every move comes from an envelope — the
 * plan that opened the session, the state a resync read back, the response to
 * each submission — so a workflow reconfigured between two runs, or a step the
 * server decides to skip, needs no change here.
 *
 * Compose-free like the capture models, and for the same reason: the ordering
 * rules are the part worth testing, and they run on a JVM with lambdas standing
 * in for the endpoints.
 *
 * Every transition is guarded on the phase it is coming from as well as on
 * whether the run has already ended. Steps report asynchronously, and an outcome
 * arriving after a cancellation must not restart a run that is over.
 */
internal class WorkflowFlowModel(
    private val scope: CoroutineScope,
    private val entry: suspend () -> Entry,
    private val fetchState: suspend (sessionId: String) -> WorkflowExecutionState,
    private val supportsStep: (WorkflowStepId) -> Boolean,
    private val onResult: (Result<WorkflowRunResult>) -> Unit,
) {

    /**
     * How the run was got hold of.
     *
     * Two ways in, one path afterwards: a session created here arrives as a plan,
     * one created by a backend arrives as the state it is already in, and both
     * are seeded through the same code that a resync uses.
     */
    sealed interface Entry {
        /** A session this screen opened. */
        data class Created(val session: WorkflowSession) : Entry

        /** A session someone else opened, now taken over. */
        data class Started(val state: WorkflowExecutionState) : Entry
    }

    /** What the screen should be showing. */
    sealed interface Phase {
        /** Opening or taking over the session. */
        data object Creating : Phase

        /**
         * A step is on screen.
         *
         * [generation] increments on every move, so returning to the same index
         * after a resync is still a different phase — which is what forces a
         * fresh step model rather than one carrying half of the last attempt.
         */
        data class RunningStep(val index: Int, val generation: Int) : Phase

        /** Re-reading the run after the server disagreed about where it was. */
        data object Resyncing : Phase

        /** Confirming the finished run against the server. */
        data object Finishing : Phase

        /** The result is out; nothing further will happen. */
        data object Finished : Phase

        /** The run never got going. Recoverable, unlike a failure mid-run. */
        data class Failed(val error: DeepIDVException) : Phase
    }

    private val _phase = MutableStateFlow<Phase>(Phase.Creating)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    /** The session being run, once there is one. */
    var sessionId: String? = null
        private set

    /** The step plan, resynced from every envelope that carries one. */
    var steps: List<WorkflowStepPlan> = emptyList()
        private set

    /** What is left of the run's attempt budget; `null` means unlimited. */
    var attemptsRemaining: Int? = null
        private set

    private var generation = 0
    private var hasFinished = false
    private var hasStarted = false

    /** Set when a conflict has already been recovered from, cleared by progress. */
    private var hasResynced = false
    private val stepResults = mutableMapOf<Int, WorkflowRunResult.StepOutcome>()
    private var job: Job? = null
    private var activeStepCancellation: (() -> Unit)? = null

    /** The step currently on screen, if one is. */
    val currentStepPlan: WorkflowStepPlan?
        get() = (_phase.value as? Phase.RunningStep)?.let { steps.getOrNull(it.index) }

    /**
     * Whether the entry failure is worth offering another go at.
     *
     * A conflict never is: it means the session is not in a state that can be
     * taken over, and asking again produces the same answer. A session that was
     * opened before the failure is likewise past the point of re-entry.
     */
    val canRetryEntry: Boolean
        get() = (_phase.value as? Phase.Failed)?.let { failed ->
            sessionId == null && failed.error.kind != DeepIDVException.Kind.CONFLICT
        } ?: false

    /** Opens the run. Repeated calls are ignored, as is a call after it has ended. */
    fun start() {
        if (hasStarted || hasFinished) return
        hasStarted = true
        runEntry()
    }

    /** Another go at an entry that failed transiently. */
    fun retryEntry() {
        if (!canRetryEntry) return
        runEntry()
    }

    /** Accepts an entry failure as the run's outcome. */
    fun dismissFailure() {
        val failed = _phase.value as? Phase.Failed ?: return
        finish(Result.failure(failed.error))
    }

    /** Ends the run as a cancellation, which is not a failure. */
    fun cancel() {
        if (hasFinished) return
        // Read before finishing, which clears it — the step still has a camera or
        // a detector of its own to shut down.
        val cancelStep = activeStepCancellation
        job?.cancel()
        job = null
        finish(Result.failure(DeepIDVException.cancelled("Workflow verification was cancelled.")))
        cancelStep?.invoke()
    }

    /**
     * Lets the step on screen be ended from here when the run is cancelled.
     *
     * Only a step that is on screen may register, and the hook is dropped the
     * moment that step reports or is moved on from — so a cancellation can never
     * reach a step that has already finished, or one that was never rendered.
     */
    fun registerActiveStepCancellation(action: () -> Unit) {
        if (hasFinished || _phase.value !is Phase.RunningStep) return
        activeStepCancellation = action
    }

    /**
     * Takes a step's envelope and moves the run to wherever it now says.
     *
     * An envelope for a step other than the one on screen ends the run: the
     * server and the screen disagreeing about what was just submitted is not
     * something to guess past.
     */
    fun stepCompleted(outcome: WorkflowStepOutcome) {
        if (hasFinished) return
        val running = _phase.value as? Phase.RunningStep ?: return
        val plan = steps.getOrNull(running.index) ?: return

        if (outcome.stepId != plan.stepId) {
            finish(
                Result.failure(
                    DeepIDVException.validation(
                        "Workflow step '${plan.stepId.value}' reported an unexpected step " +
                            "'${outcome.stepId.value}'.",
                    ),
                ),
            )
            return
        }

        // The step has had its say; whatever is cancelled from here on is not it.
        activeStepCancellation = null
        attemptsRemaining = outcome.attemptsRemaining
        // A step that reported is progress, whether or not it passed: the next
        // conflict is a new disagreement rather than the same one repeating.
        hasResynced = false

        val priorAttempts = stepResults[running.index]?.attempts ?: 0
        stepResults[running.index] = WorkflowRunResult.StepOutcome(
            stepId = outcome.stepId,
            status = outcome.stepStatus,
            attempts = priorAttempts + outcome.attempts,
            failure = outcome.failure,
        )

        val next = outcome.currentStep
        if (outcome.isTerminalRun || next == null) finalize(outcome) else moveToStep(next)
    }

    /**
     * Takes a step's failure.
     *
     * A conflict is the one kind worth doing something about: the server has said
     * where the run really is, so it is read back and re-rendered once. Everything
     * else ends the run.
     */
    fun stepFailed(error: DeepIDVException) {
        if (hasFinished) return
        if (_phase.value !is Phase.RunningStep) return

        activeStepCancellation = null
        if (error.kind == DeepIDVException.Kind.CONFLICT && error.conflict?.currentStep != null) {
            recoverFromConflict(error)
        } else {
            finish(Result.failure(error))
        }
    }

    private fun runEntry() {
        _phase.value = Phase.Creating
        job = scope.launch {
            val opened = try {
                entry()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _phase.value = Phase.Failed(asDeepIDVException(e))
                return@launch
            }
            when (opened) {
                is Entry.Created -> applySession(opened.session)
                is Entry.Started -> applyAndRender(opened.state)
            }
        }
    }

    /** Seeds a run from the plan its creation returned. */
    private fun applySession(session: WorkflowSession) {
        sessionId = session.sessionId
        steps = session.steps
        val index = session.currentStep
        // A session created with nothing to run is finished before it started —
        // and there is no envelope to fall back on if the read of it fails.
        if (index != null) moveToStep(index) else finalize(null)
    }

    /** Seeds a run from a state read, then renders wherever the server says it is. */
    private fun applyAndRender(state: WorkflowExecutionState) {
        sessionId = state.sessionId
        attemptsRemaining = state.attemptsRemaining
        steps = state.steps.map { step ->
            WorkflowStepPlan(
                stepId = step.stepId,
                status = step.status,
                requirements = step.requirements,
            )
        }
        stepResults.clear()
        state.steps.forEachIndexed { index, step ->
            stepResults[index] = WorkflowRunResult.StepOutcome(
                stepId = step.stepId,
                status = step.status,
                attempts = step.attempts,
                failure = step.failure,
            )
        }

        val next = state.currentStep
        if (state.isTerminalRun || next == null) {
            finish(Result.success(WorkflowRunResult.from(state)))
        } else {
            moveToStep(next)
        }
    }

    /**
     * Renders the step at [index], or ends the run because it cannot be.
     *
     * Both refusals are the same kind of problem seen from two angles: the server
     * is asking for something this build has no answer for. Failing here names it
     * precisely, which is worth more to whoever has to fix the workflow than a
     * blank screen would be.
     */
    private fun moveToStep(index: Int) {
        // Whatever step was on screen is being replaced; the new one registers
        // its own hook once it is rendered.
        activeStepCancellation = null
        val plan = steps.getOrNull(index)
        if (plan == null) {
            finish(
                Result.failure(
                    DeepIDVException.validation(
                        "Workflow current step $index is outside its step plan.",
                    ),
                ),
            )
            return
        }
        if (!supportsStep(plan.stepId)) {
            finish(
                Result.failure(
                    DeepIDVException.validation(
                        "This SDK does not support workflow step '${plan.stepId.value}'.",
                    ),
                ),
            )
            return
        }
        generation += 1
        _phase.value = Phase.RunningStep(index = index, generation = generation)
    }

    /**
     * Reads the run back after a conflict and carries on from where the server
     * says it is.
     *
     * Once, and only once between two submissions. A second conflict with nothing
     * having succeeded in between is not a screen that has fallen behind — it is
     * a run that cannot progress, and retrying it forever would hide that.
     */
    private fun recoverFromConflict(error: DeepIDVException) {
        val id = sessionId
        if (hasResynced || id == null) {
            finish(Result.failure(error))
            return
        }
        hasResynced = true
        _phase.value = Phase.Resyncing
        job = scope.launch {
            val state = try {
                fetchState(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                finish(Result.failure(asDeepIDVException(e)))
                return@launch
            }
            applyAndRender(state)
        }
    }

    /**
     * Confirms the finished run against the server.
     *
     * The result is built from a state read rather than from what was collected
     * along the way, so it matches the server by construction. [outcome] is the
     * envelope that ended the run, and it is what the result falls back to when
     * that read is the one thing that fails — a run that finished should not be
     * reported as a failure because the confirmation of it did not arrive.
     */
    private fun finalize(outcome: WorkflowStepOutcome?) {
        val id = sessionId
        if (id == null) {
            finish(
                Result.failure(DeepIDVException.validation("The workflow run has no session.")),
            )
            return
        }
        _phase.value = Phase.Finishing
        job = scope.launch {
            val state = try {
                fetchState(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val error = asDeepIDVException(e)
                if (outcome != null) {
                    finish(Result.success(fallbackResult(id, outcome)))
                } else {
                    finish(Result.failure(error))
                }
                return@launch
            }
            finish(Result.success(WorkflowRunResult.from(state)))
        }
    }

    /** The best account of the run that can be given without the server's own. */
    private fun fallbackResult(
        sessionId: String,
        outcome: WorkflowStepOutcome,
    ): WorkflowRunResult = WorkflowRunResult(
        sessionId = sessionId,
        sessionStatus = outcome.sessionStatus,
        sessionProgress = outcome.sessionProgress,
        steps = steps.mapIndexed { index, plan ->
            stepResults[index] ?: WorkflowRunResult.StepOutcome(
                stepId = plan.stepId,
                status = plan.status,
                attempts = 0,
                failure = null,
            )
        },
        sessionFailure = outcome.sessionFailure,
    )

    /**
     * Everything a host catches from this screen is a [DeepIDVException], so
     * anything else is wrapped rather than passed through and breaking that.
     */
    private fun asDeepIDVException(error: Throwable): DeepIDVException =
        error as? DeepIDVException
            ?: DeepIDVException.network("Workflow verification failed unexpectedly.", error)

    /** Reports the outcome, at most once for the life of the model. */
    private fun finish(result: Result<WorkflowRunResult>) {
        if (hasFinished) return
        hasFinished = true
        activeStepCancellation = null
        _phase.value = Phase.Finished
        onResult(result)
    }
}

/** Whether a state read says the run is over. */
internal val WorkflowExecutionState.isTerminalRun: Boolean
    get() = isRunTerminal(currentStep, status, sessionProgress)
