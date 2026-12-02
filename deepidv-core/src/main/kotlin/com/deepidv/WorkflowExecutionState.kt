package com.deepidv

/**
 * One step of a workflow as it currently stands, attempts and all.
 *
 * [failure] is the server's classification of the last failed attempt, present
 * while the step can still be retried and once it has failed for good.
 * Timestamps are the strings the server sent, ISO-8601, and are never parsed here.
 */
data class WorkflowStepState(
    val stepId: WorkflowStepId,
    val status: WorkflowStepStatus,
    val attempts: Int,
    val startedAt: String?,
    val completedAt: String?,
    val failure: WorkflowFailure? = null,
    val requirements: StepRequirements,
)

/**
 * The whole run as the server sees it — the authoritative answer to "where is
 * this session, and what is left to do".
 *
 * [currentStep] indexes into [steps], and is `null` once the run is over.
 * [attemptsRemaining] is the budget across the run; `null` means unlimited. Both
 * are read from here rather than computed, so the SDK and the server can never
 * disagree about whether another try is allowed.
 *
 * [sessionFailure] says why the run ended without reaching submission, when it did.
 */
data class WorkflowExecutionState(
    val sessionId: String,
    val status: SessionStatus,
    val sessionProgress: SessionProgress,
    val steps: List<WorkflowStepState>,
    val currentStep: Int?,
    val attemptsRemaining: Int?,
    val sessionFailure: WorkflowSessionFailure? = null,
) {
    /**
     * Whether the run is over: no current step, a completed run, or a status
     * that only a finished session can have. The server's raw `AUTO_APPROVE` and
     * `DECLINED` are already mapped to [SessionStatus.VERIFIED] and
     * [SessionStatus.REJECTED] by the time they get here.
     */
    @InternalDeepIDVApi
    val isTerminal: Boolean
        get() = currentStep == null ||
            sessionProgress == SessionProgress.COMPLETED ||
            status in terminalStatuses

    private companion object {
        val terminalStatuses = setOf(
            SessionStatus.SUBMITTED,
            SessionStatus.FAILED,
            SessionStatus.COMPLETED,
            SessionStatus.EXPIRED,
            SessionStatus.VERIFIED,
            SessionStatus.REJECTED,
        )
    }
}
