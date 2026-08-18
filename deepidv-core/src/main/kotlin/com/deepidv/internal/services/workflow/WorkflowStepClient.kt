package com.deepidv.internal.services.workflow

import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowStepId
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.Auth
import com.deepidv.internal.models.workflow.StepEnvelopeWire
import com.deepidv.internal.models.workflow.decodeStepShape
import com.deepidv.internal.models.workflow.toResult
import kotlinx.serialization.json.JsonObject

/**
 * The one route every step submission takes.
 *
 * Nothing step-specific lives here: the body and the payload reader both arrive
 * from the definition that owns the step, so adding a step type never means
 * touching this class.
 *
 * The body is parsed once into an object and read twice — the shared envelope
 * from it, then the step's own keys from the very same object, because the
 * server spreads them at the same level rather than nesting them.
 */
internal class WorkflowStepClient(val api: ApiClient) {

    suspend inline fun <reified Body, Payload> submit(
        sessionId: String,
        stepId: WorkflowStepId,
        body: Body,
        decodePayload: (JsonObject) -> Payload,
    ): StepSubmissionResult<Payload> {
        val json: JsonObject = api.post(path = path(sessionId, stepId), body = body)
        val envelope = decodeStepShape<StepEnvelopeWire>(
            json,
            "the '${stepId.value}' step response",
        )
        return envelope.toResult(decodePayload(json))
    }

    /** The step endpoint, with the step id in the path exactly as the server spells it. */
    fun path(sessionId: String, stepId: WorkflowStepId): String =
        "/v1/sessions/${Auth.encodePathSegment(sessionId)}/steps/${Auth.encodePathSegment(stepId.value)}"
}
