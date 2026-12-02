package com.deepidv.internal.models.workflow

import com.deepidv.DeepIDVException
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.WorkflowSession
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepPlan
import com.deepidv.WorkflowStepStatus
import com.deepidv.internal.services.workflow.WorkflowStepRegistry
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * The create-session response as it comes off the wire.
 *
 * `requirements` stays an undecoded [JsonElement] on purpose: what it means
 * depends on `step_id`, and only the step registry knows how to read it — or
 * that it cannot, which is an answer rather than a failure.
 */
@Serializable
internal data class WorkflowSessionWire(
    @SerialName("session_id") val sessionId: String,
    @SerialName("expires_at") val expiresAt: String? = null,
    val steps: List<WorkflowStepPlanWire> = emptyList(),
    @SerialName("current_step") val currentStep: Int? = null,
)

/** One planned step: its type, where it stands, and its configuration. */
@Serializable
internal data class WorkflowStepPlanWire(
    @SerialName("step_id") val stepId: String,
    val status: String,
    val requirements: JsonElement? = null,
)

internal fun WorkflowSessionWire.toSession(): WorkflowSession = WorkflowSession(
    sessionId = sessionId,
    expiresAt = expiresAt,
    steps = steps.map { it.toPlan() },
    currentStep = currentStep,
)

internal fun WorkflowStepPlanWire.toPlan(): WorkflowStepPlan {
    val id = WorkflowStepId(stepId)
    return WorkflowStepPlan(
        stepId = id,
        status = status.toStepStatus(),
        requirements = WorkflowStepRegistry.decodeRequirements(id, requirements),
    )
}

/**
 * Reads one of the contract's closed sets.
 *
 * A value outside the set is a malformed response rather than a step type the
 * SDK has yet to learn about, so it surfaces the same way any other unreadable
 * body does. Only the open sets — step ids and session statuses — tolerate
 * something they have never seen.
 */
internal fun String.toStepStatus(): WorkflowStepStatus =
    WorkflowStepStatus.entries.firstOrNull { it.name == this }
        ?: throw unknownValue("workflow step status", this)

internal fun String.toSessionProgress(): SessionProgress =
    SessionProgress.entries.firstOrNull { it.name == this }
        ?: throw unknownValue("session progress", this)

/**
 * Reads a raw session status as the public one: the server's automatic
 * decisions (`AUTO_APPROVE`, `DECLINED`) surface as [SessionStatus.VERIFIED] and
 * [SessionStatus.REJECTED]; every other value passes through unchanged.
 */
internal fun String.toSessionStatus(): SessionStatus = when (this) {
    "AUTO_APPROVE" -> SessionStatus.VERIFIED
    "DECLINED" -> SessionStatus.REJECTED
    else -> SessionStatus(this)
}

private fun unknownValue(what: String, value: String): DeepIDVException =
    DeepIDVException.api("Unknown $what '$value' in response.")
