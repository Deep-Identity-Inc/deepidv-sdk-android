package com.deepidv.internal.models.workflow

import com.deepidv.WorkflowExecutionState
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepState
import com.deepidv.internal.services.workflow.WorkflowStepRegistry
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * The execution-state response.
 *
 * The same shape backs both the state read and the start call, which is what
 * lets a run be seeded identically whether it was just created here or handed
 * over from a backend that created it.
 */
@Serializable
internal data class WorkflowExecutionStateWire(
    @SerialName("session_id") val sessionId: String,
    val status: String,
    @SerialName("session_progress") val sessionProgress: String,
    val steps: List<WorkflowStepStateWire> = emptyList(),
    @SerialName("current_step") val currentStep: Int? = null,
    @SerialName("attempts_remaining") val attemptsRemaining: Int? = null,
    @SerialName("session_failure") val sessionFailure: JsonElement? = null,
)

/** A planned step plus everything the run has since recorded against it. */
@Serializable
internal data class WorkflowStepStateWire(
    @SerialName("step_id") val stepId: String,
    val status: String,
    val attempts: Int = 0,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("completed_at") val completedAt: String? = null,
    val failure: JsonElement? = null,
    val requirements: JsonElement? = null,
)

internal fun WorkflowExecutionStateWire.toState(): WorkflowExecutionState = WorkflowExecutionState(
    sessionId = sessionId,
    status = status.toSessionStatus(),
    sessionProgress = sessionProgress.toSessionProgress(),
    steps = steps.map { it.toStepState() },
    currentStep = currentStep,
    attemptsRemaining = attemptsRemaining,
    sessionFailure = sessionFailure.toSessionFailure(),
)

internal fun WorkflowStepStateWire.toStepState(): WorkflowStepState {
    val id = WorkflowStepId(stepId)
    return WorkflowStepState(
        stepId = id,
        status = status.toStepStatus(),
        attempts = attempts,
        startedAt = startedAt,
        completedAt = completedAt,
        failure = failure.toWorkflowFailure(),
        requirements = WorkflowStepRegistry.decodeRequirements(id, requirements),
    )
}
