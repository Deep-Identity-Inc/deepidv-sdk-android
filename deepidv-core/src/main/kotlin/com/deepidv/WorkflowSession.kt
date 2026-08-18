package com.deepidv

/**
 * One step of a workflow as it was planned, before the run touches it.
 *
 * [requirements] is what the capture UI is driven from — which documents are
 * asked for, which of them need a reverse side, which types are accepted.
 */
data class WorkflowStepPlan(
    val stepId: WorkflowStepId,
    val status: WorkflowStepStatus,
    val requirements: StepRequirements,
)

/**
 * A freshly opened workflow session.
 *
 * [currentStep] indexes into [steps]. It is `null` when there is nothing left to
 * run, which for a newly created session means the workflow had no runnable step
 * to begin with.
 *
 * [expiresAt] is kept as the string the server sent, ISO-8601. Nothing in the
 * SDK compares it against a clock — the backend is the authority on expiry, and
 * a device whose clock is wrong should not get to decide otherwise.
 */
data class WorkflowSession(
    val sessionId: String,
    val expiresAt: String?,
    val steps: List<WorkflowStepPlan>,
    val currentStep: Int?,
)
