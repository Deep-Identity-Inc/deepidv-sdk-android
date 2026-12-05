package com.deepidv.ui.workflow

import com.deepidv.WorkflowStepId
import com.deepidv.ui.workflow.steps.CustomFaceLivenessWorkflowStep
import com.deepidv.ui.workflow.steps.IdVerificationWorkflowStep
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WorkflowStepUiRegistryTest {

    @Test
    fun `the runner renders id verification and face liveness and nothing else`() {
        assertTrue(WorkflowStepUiRegistry.supports(WorkflowStepId.ID_VERIFICATION))
        assertTrue(WorkflowStepUiRegistry.supports(WorkflowStepId.FACE_LIVENESS))
        assertFalse(WorkflowStepUiRegistry.supports(WorkflowStepId("AML_SCREENING")))
    }

    @Test
    fun `a step is rendered only when its requirements match its type`() {
        assertSame(
            IdVerificationWorkflowStep,
            WorkflowStepUiRegistry.flowFor(WorkflowStepId.ID_VERIFICATION, idRequirements()),
        )
        assertNull(WorkflowStepUiRegistry.flowFor(WorkflowStepId.FACE_LIVENESS, idRequirements()))
        assertNull(WorkflowStepUiRegistry.flowFor(WorkflowStepId.ID_VERIFICATION, livenessRequirements()))
    }

    @Test
    fun `face liveness is rendered by the native custom liveness step`() {
        assertSame(
            CustomFaceLivenessWorkflowStep,
            WorkflowStepUiRegistry.flowFor(WorkflowStepId.FACE_LIVENESS, livenessRequirements()),
        )
    }

    @Test
    fun `a step type with no UI has no flow`() {
        assertNull(WorkflowStepUiRegistry.flowFor(WorkflowStepId("AML_SCREENING"), livenessRequirements()))
        assertNull(WorkflowStepUiRegistry.flowFor(WorkflowStepId("AML_SCREENING"), idRequirements()))
    }
}
