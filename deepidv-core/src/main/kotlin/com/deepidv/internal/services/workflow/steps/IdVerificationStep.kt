package com.deepidv.internal.services.workflow.steps

import com.deepidv.DeepIDVException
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
 *
 * A server too old to know the classifier's fields rejects them as a validation
 * error. So when a submission carrying them is rejected that way, it is sent once
 * more without them, and that second outcome — result or error — is final. Any
 * other error, or a rejection of a submission without them, propagates as is.
 */
internal suspend fun WorkflowService.submitIdVerification(
    sessionId: String,
    submission: IdVerificationSubmission,
): StepSubmissionResult<EmptyStepPayload> {
    requireSessionId(sessionId)
    return try {
        submitIdVerificationOnce(sessionId, submission)
    } catch (error: DeepIDVException) {
        if (error.kind != DeepIDVException.Kind.VALIDATION || !submission.hasClassifierFields) throw error
        submitIdVerificationOnce(sessionId, submission.withoutClassifierFields)
    }
}

private suspend fun WorkflowService.submitIdVerificationOnce(
    sessionId: String,
    submission: IdVerificationSubmission,
): StepSubmissionResult<EmptyStepPayload> =
    steps.submit<IdVerificationSubmissionWire, EmptyStepPayload>(
        sessionId = sessionId,
        stepId = IdVerificationStep.stepId,
        body = submission.toWire(),
        decodePayload = { EmptyStepPayload },
    )
