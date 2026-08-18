package com.deepidv

/**
 * How a workflow run ended.
 *
 * A run whose attempt budget was spent is still a *result*, not a failure: it
 * arrives here with a [sessionStatus] of `FAILED` and a reason on the step that
 * ran out. What a host catches instead is the run breaking down — a network
 * failure, a cancellation, a step this SDK cannot render.
 *
 * The verdict itself is not here and is not the device's to compute. The server
 * finalises the session, and whether the person was verified resolves downstream
 * of that.
 */
data class WorkflowRunResult(
    val sessionId: String,
    val sessionStatus: SessionStatus,
    val sessionProgress: SessionProgress,
    val steps: List<StepOutcome>,
) {

    /** Where one step finished, and how many tries it took. */
    data class StepOutcome(
        val stepId: WorkflowStepId,
        val status: WorkflowStepStatus,
        val attempts: Int,
        val failureReason: String?,
    )

    companion object {
        /**
         * Builds the result from a state read, so it matches the server by
         * construction rather than by accumulation.
         *
         * Not part of the supported surface; it exists for the SDK's own screen,
         * which lives in a different Gradle module.
         */
        @InternalDeepIDVApi
        fun from(state: WorkflowExecutionState): WorkflowRunResult = WorkflowRunResult(
            sessionId = state.sessionId,
            sessionStatus = state.status,
            sessionProgress = state.sessionProgress,
            steps = state.steps.map { step ->
                StepOutcome(
                    stepId = step.stepId,
                    status = step.status,
                    attempts = step.attempts,
                    failureReason = step.failureReason,
                )
            },
        )
    }
}
