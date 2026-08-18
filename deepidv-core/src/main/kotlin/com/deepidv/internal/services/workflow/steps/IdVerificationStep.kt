package com.deepidv.internal.services.workflow.steps

import com.deepidv.EmptyStepPayload
import com.deepidv.IdVerificationSubmission
import com.deepidv.StepRequirements
import com.deepidv.StepSubmissionResult
import com.deepidv.WorkflowStepId
import com.deepidv.internal.models.workflow.IdVerificationRequirementsWire
import com.deepidv.internal.models.workflow.IdVerificationSubmissionWire
import com.deepidv.internal.models.workflow.toRequirements
import com.deepidv.internal.models.workflow.toWire
import com.deepidv.internal.services.workflow.WorkflowService
import com.deepidv.internal.services.workflow.WorkflowStepDefinition
import com.deepidv.internal.services.workflow.decodeRequirementsBody
import com.deepidv.internal.services.workflow.requireSessionId
import kotlinx.serialization.json.JsonElement

/** The document-and-selfie step: how to read its configuration, and how to submit it. */
internal object IdVerificationStep : WorkflowStepDefinition {

    override val stepId: WorkflowStepId = WorkflowStepId.ID_VERIFICATION

    override fun decodeRequirements(json: JsonElement): StepRequirements =
        decodeRequirementsBody<IdVerificationRequirementsWire>(stepId, json).toRequirements()
}

/**
 * Submits the captured documents and selfie.
 *
 * A submission the checks went against is **not** an error: it comes back as an
 * ordinary result carrying a failed step status, the server's reason, and what
 * is left of the attempt budget. Only the call itself breaking down throws.
 *
 * The file keys in [submission] are echoed exactly as a session upload handed
 * them over.
 */
internal suspend fun WorkflowService.submitIdVerification(
    sessionId: String,
    submission: IdVerificationSubmission,
): StepSubmissionResult<EmptyStepPayload> {
    requireSessionId(sessionId)
    return steps.submit<IdVerificationSubmissionWire, EmptyStepPayload>(
        sessionId = sessionId,
        stepId = IdVerificationStep.stepId,
        body = submission.toWire(),
        decodePayload = { EmptyStepPayload },
    )
}
