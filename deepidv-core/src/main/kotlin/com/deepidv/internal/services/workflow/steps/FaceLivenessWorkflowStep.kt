@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.internal.services.workflow.steps

import com.deepidv.InternalDeepIDVApi
import com.deepidv.StepRequirements
import com.deepidv.WorkflowStepId
import com.deepidv.internal.models.workflow.FaceLivenessRequirementsWire
import com.deepidv.internal.models.workflow.toRequirements
import com.deepidv.internal.services.workflow.WorkflowStepDefinition
import com.deepidv.internal.services.workflow.decodeRequirementsBody
import kotlinx.serialization.json.JsonElement

/** The liveness step's plan entry. Running it is the custom liveness service's job. */
internal object FaceLivenessWorkflowStep : WorkflowStepDefinition {

    override val stepId: WorkflowStepId = WorkflowStepId.FACE_LIVENESS

    override fun decodeRequirements(json: JsonElement): StepRequirements =
        decodeRequirementsBody<FaceLivenessRequirementsWire>(stepId, json).toRequirements()
}
