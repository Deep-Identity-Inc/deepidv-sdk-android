package com.deepidv.internal.services.workflow

import com.deepidv.DeepIDVException
import com.deepidv.StepRequirements
import com.deepidv.WorkflowStepId
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.services.workflow.steps.FaceLivenessWorkflowStep
import com.deepidv.internal.services.workflow.steps.IdVerificationStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlinx.serialization.json.JsonNull

class WorkflowStepRegistryTest {

    @Test
    fun `the registry answers for exactly the step types this sdk can run`() {
        assertEquals(
            setOf(WorkflowStepId.ID_VERIFICATION, WorkflowStepId.FACE_LIVENESS),
            WorkflowStepRegistry.entries.keys,
        )
        assertEquals(IdVerificationStep, WorkflowStepRegistry.entries[WorkflowStepId.ID_VERIFICATION])
        assertEquals(
            FaceLivenessWorkflowStep,
            WorkflowStepRegistry.entries[WorkflowStepId.FACE_LIVENESS],
        )
    }

    @Test
    fun `a registry miss is unsupported rather than a throw`() {
        val stepId = WorkflowStepId("PROOF_OF_ADDRESS")

        val decoded = WorkflowStepRegistry.decodeRequirements(
            stepId,
            DeepIDVJson.parseToJsonElement("""{"whatever":true}"""),
        )

        assertEquals(StepRequirements.Unsupported(stepId), decoded)
    }

    @Test
    fun `a missing or null body is unsupported for a known step too`() {
        val id = WorkflowStepId.ID_VERIFICATION

        assertEquals(
            StepRequirements.Unsupported(id),
            WorkflowStepRegistry.decodeRequirements(id, null),
        )
        assertEquals(
            StepRequirements.Unsupported(id),
            WorkflowStepRegistry.decodeRequirements(id, JsonNull),
        )
    }

    @Test
    fun `a known step decodes through its own definition`() {
        val decoded = WorkflowStepRegistry.decodeRequirements(
            WorkflowStepId.FACE_LIVENESS,
            DeepIDVJson.parseToJsonElement(livenessRequirements),
        )

        val liveness = assertIs<StepRequirements.FaceLiveness>(decoded)
        assertEquals(80, liveness.confidenceThreshold)
    }

    @Test
    fun `a known step with the wrong shape throws where an unknown one would not`() {
        val error = assertFailsWith<DeepIDVException> {
            WorkflowStepRegistry.decodeRequirements(
                WorkflowStepId.FACE_LIVENESS,
                DeepIDVJson.parseToJsonElement("""{"challenge_type":true}"""),
            )
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
    }
}
