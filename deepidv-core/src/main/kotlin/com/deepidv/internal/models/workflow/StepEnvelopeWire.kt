@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.internal.models.workflow

import com.deepidv.DeepIDVException
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessCompletePayload
import com.deepidv.LivenessStartPayload
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowStepId
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.LivenessSessionWire
import com.deepidv.internal.models.toSession
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * The fields every step submission answers with, whichever step it was.
 *
 * A step type that carries more puts its own keys alongside these rather than
 * under them, so the envelope and the payload are two reads of one object.
 */
@Serializable
internal data class StepEnvelopeWire(
    @SerialName("step_id") val stepId: String,
    @SerialName("step_status") val stepStatus: String,
    val failure: JsonElement? = null,
    @SerialName("session_failure") val sessionFailure: JsonElement? = null,
    @SerialName("current_step") val currentStep: Int? = null,
    @SerialName("attempts_remaining") val attemptsRemaining: Int? = null,
    @SerialName("session_status") val sessionStatus: String,
    @SerialName("session_progress") val sessionProgress: String,
)

/** What a liveness `start` adds: the session the challenge streams against. */
@Serializable
internal data class LivenessStartWire(val liveness: LivenessSessionWire)

/** What a liveness `complete` adds: the score the attempt was given. */
@Serializable
internal data class LivenessCompleteWire(val liveness: Outcome) {

    @Serializable
    internal data class Outcome(val status: String, val confidence: Double, val passed: Boolean)
}

internal fun <Payload> StepEnvelopeWire.toResult(payload: Payload): StepSubmissionResult<Payload> =
    StepSubmissionResult(
        stepId = WorkflowStepId(stepId),
        stepStatus = stepStatus.toStepStatus(),
        failure = failure.toWorkflowFailure(),
        sessionFailure = sessionFailure.toSessionFailure(),
        currentStep = currentStep,
        attemptsRemaining = attemptsRemaining,
        sessionStatus = sessionStatus.toSessionStatus(),
        sessionProgress = sessionProgress.toSessionProgress(),
        payload = payload,
    )

internal fun LivenessStartWire.toPayload(): LivenessStartPayload =
    LivenessStartPayload(liveness = liveness.toSession())

internal fun LivenessCompleteWire.toPayload(): LivenessCompletePayload = LivenessCompletePayload(
    liveness = LivenessCompletePayload.Outcome(
        status = liveness.status,
        confidence = liveness.confidence,
        passed = liveness.passed,
    ),
)

/**
 * Reads one shape out of an already-parsed body.
 *
 * The envelope and the step's own keys sit at the same level, so both are
 * decoded from the same object instead of the body being parsed twice. A shape
 * that will not read is a contract mismatch, reported the way any other
 * unreadable response is.
 */
internal inline fun <reified T> decodeStepShape(json: JsonObject, what: String): T =
    try {
        DeepIDVJson.decodeFromJsonElement<T>(json)
    } catch (e: IllegalArgumentException) {
        throw DeepIDVException.api("Failed to decode $what.", cause = e)
    }
