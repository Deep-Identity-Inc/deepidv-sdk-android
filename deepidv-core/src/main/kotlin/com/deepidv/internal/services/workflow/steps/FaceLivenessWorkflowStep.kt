@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.internal.services.workflow.steps

import com.deepidv.DeepIDVException
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessCompletePayload
import com.deepidv.LivenessStartPayload
import com.deepidv.StepRequirements
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowStepId
import com.deepidv.internal.models.workflow.FaceLivenessActionBody
import com.deepidv.internal.models.workflow.FaceLivenessRequirementsWire
import com.deepidv.internal.models.workflow.LivenessCompleteWire
import com.deepidv.internal.models.workflow.LivenessStartWire
import com.deepidv.internal.models.workflow.decodeStepShape
import com.deepidv.internal.models.workflow.toPayload
import com.deepidv.internal.models.workflow.toRequirements
import com.deepidv.internal.services.workflow.WorkflowService
import com.deepidv.internal.services.workflow.WorkflowStepDefinition
import com.deepidv.internal.services.workflow.decodeRequirementsBody
import com.deepidv.internal.services.workflow.requireSessionId
import kotlin.time.Duration
import kotlinx.serialization.json.JsonElement

/**
 * The liveness step.
 *
 * A workflow's liveness check runs entirely through the step endpoint — the
 * standalone session endpoints are a separate product with separate billing, and
 * a run that mixed the two would leave the server with a session it never issued.
 */
internal object FaceLivenessWorkflowStep : WorkflowStepDefinition {

    override val stepId: WorkflowStepId = WorkflowStepId.FACE_LIVENESS

    override fun decodeRequirements(json: JsonElement): StepRequirements =
        decodeRequirementsBody<FaceLivenessRequirementsWire>(stepId, json).toRequirements()

    /** The one conflict reason worth waiting on rather than reporting. */
    const val RESULT_NOT_READY: String = "FACE_LIVENESS_RESULT_NOT_READY"
}

/**
 * Mints the session the challenge streams against.
 *
 * Sessions are single-use and short-lived, so every attempt calls this again;
 * there is nothing to salvage from an attempt that has already been spent.
 */
internal suspend fun WorkflowService.startFaceLiveness(
    sessionId: String,
): StepSubmissionResult<LivenessStartPayload> {
    requireSessionId(sessionId)
    return steps.submit<FaceLivenessActionBody, LivenessStartPayload>(
        sessionId = sessionId,
        stepId = FaceLivenessWorkflowStep.stepId,
        body = FaceLivenessActionBody.START,
        decodePayload = { json ->
            decodeStepShape<LivenessStartWire>(json, "the liveness session").toPayload()
        },
    )
}

/**
 * Asks for the verdict once the challenge is over, waiting for it if the score
 * has not landed yet.
 *
 * The detector's completion carries no score — by design, the verdict is only
 * ever the server's to give — so the result is asked for here instead, and the
 * server answers a conflict for as long as it is still resolving. The cap
 * matters: without one, a session that will never resolve would be waited on
 * forever.
 *
 * Every other conflict, a not-yet-started step included, surfaces immediately.
 * A verdict that went against the person is a perfectly ordinary result, not an
 * error, and going again means a fresh [startFaceLiveness].
 */
internal suspend fun WorkflowService.completeFaceLiveness(
    sessionId: String,
): StepSubmissionResult<LivenessCompletePayload> {
    requireSessionId(sessionId)

    // Checked before sleeping rather than after, so the last wait that would
    // overrun the cap is never taken and the elapsed time stays honest.
    var elapsed = Duration.ZERO
    while (true) {
        try {
            return steps.submit<FaceLivenessActionBody, LivenessCompletePayload>(
                sessionId = sessionId,
                stepId = FaceLivenessWorkflowStep.stepId,
                body = FaceLivenessActionBody.COMPLETE,
                decodePayload = { json ->
                    decodeStepShape<LivenessCompleteWire>(json, "the liveness verdict").toPayload()
                },
            )
        } catch (e: DeepIDVException) {
            val notReady = e.kind == DeepIDVException.Kind.CONFLICT &&
                e.conflict?.failureReason == FaceLivenessWorkflowStep.RESULT_NOT_READY
            if (!notReady) throw e

            if (elapsed + pollInterval > pollTimeout) {
                throw DeepIDVException.timeout(
                    "Face-liveness result still not ready after ${pollTimeout.inWholeSeconds}s",
                )
            }
            pollSleeper(pollInterval)
            elapsed += pollInterval
        }
    }
}
