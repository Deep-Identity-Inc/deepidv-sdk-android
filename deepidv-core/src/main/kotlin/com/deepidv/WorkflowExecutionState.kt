package com.deepidv

/**
 * One step of a workflow as it currently stands, attempts and all.
 *
 * [failureReason] is the server's machine-readable reason for the last failed
 * attempt, e.g. `FACE_LIVENESS_NOT_PASSED`. Timestamps are the strings the
 * server sent, ISO-8601, and are never parsed here.
 */
data class WorkflowStepState(
    val stepId: WorkflowStepId,
    val status: WorkflowStepStatus,
    val attempts: Int,
    val startedAt: String?,
    val completedAt: String?,
    val failureReason: String?,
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
 */
data class WorkflowExecutionState(
    val sessionId: String,
    val status: SessionStatus,
    val sessionProgress: SessionProgress,
    val steps: List<WorkflowStepState>,
    val currentStep: Int?,
    val attemptsRemaining: Int?,
)
