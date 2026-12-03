package com.deepidv.ui.workflow

import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowSessionFailure
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorkflowStepOutcomeTest {

    @Test
    fun `the state projects onto the step's outcome`() {
        val failure = WorkflowFailure(
            code = WorkflowFailure.Code.LIVENESS_FAILED,
            category = WorkflowFailure.Category.LIVENESS,
            userAction = WorkflowFailure.UserAction.RETRY_LIVENESS,
            isRetryable = true,
            message = "Liveness check failed",
        )
        val sessionFailure = WorkflowSessionFailure(
            code = WorkflowSessionFailure.Code.STEP_BLOCKED,
            stepId = WorkflowStepId.FACE_LIVENESS,
            failure = failure,
        )
        val execution = state(
            currentStep = 1,
            status = SessionStatus.STARTED,
            sessionProgress = SessionProgress.STARTED,
            attemptsRemaining = 1,
            steps = listOf(
                stepState(WorkflowStepId.ID_VERIFICATION, WorkflowStepStatus.COMPLETED, attempts = 2),
                stepState(WorkflowStepId.FACE_LIVENESS, WorkflowStepStatus.IN_PROGRESS, attempts = 1, failure = failure),
            ),
            sessionFailure = sessionFailure,
        )

        val outcome = WorkflowStepOutcome.fromState(WorkflowStepId.FACE_LIVENESS, execution)

        assertEquals(
            WorkflowStepOutcome(
                stepId = WorkflowStepId.FACE_LIVENESS,
                stepStatus = WorkflowStepStatus.IN_PROGRESS,
                failure = failure,
                currentStep = 1,
                attemptsRemaining = 1,
                sessionStatus = SessionStatus.STARTED,
                sessionProgress = SessionProgress.STARTED,
                attempts = 1,
                sessionFailure = sessionFailure,
            ),
            outcome,
        )
    }

    @Test
    fun `a state without the step has no outcome`() {
        val execution = state(steps = listOf(stepState(WorkflowStepId.ID_VERIFICATION)))

        assertNull(WorkflowStepOutcome.fromState(WorkflowStepId.FACE_LIVENESS, execution))
    }
}
