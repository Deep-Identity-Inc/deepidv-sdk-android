package com.deepidv

import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.workflow.WorkflowExecutionStateWire
import com.deepidv.internal.models.workflow.WorkflowSessionWire
import com.deepidv.internal.models.workflow.toSession
import com.deepidv.internal.models.workflow.toState
import com.deepidv.internal.services.workflow.createSessionBody
import com.deepidv.internal.services.workflow.executionStateBody
import com.deepidv.internal.services.workflow.idRequirements
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun session(json: String): WorkflowSession =
    DeepIDVJson.decodeFromString<WorkflowSessionWire>(json).toSession()

private fun state(json: String): WorkflowExecutionState =
    DeepIDVJson.decodeFromString<WorkflowExecutionStateWire>(json).toState()

class WorkflowModelsDecodingTest {

    @Test
    fun `each step type decodes onto its own requirements`() {
        val steps = session(createSessionBody).steps

        val documents = assertIs<StepRequirements.IdVerification>(steps[0].requirements)
        assertTrue(!documents.document.requireFrontOnly)
        assertTrue(!documents.document.requireSecondaryId)
        assertTrue(!documents.document.requireTertiaryId)
        assertEquals(listOf("CA", "NY"), documents.document.validStates)

        val liveness = assertIs<StepRequirements.FaceLiveness>(steps[1].requirements)
        assertEquals("FaceMovementAndLightChallenge", liveness.challengeType)
        assertEquals(80, liveness.confidenceThreshold)
    }

    @Test
    fun `a step type this sdk has never heard of decodes as unsupported`() {
        val decoded = session(
            """
                {"session_id":"sess-1","current_step":0,"steps":[
                  {"step_id":"PROOF_OF_ADDRESS","status":"PENDING",
                   "requirements":{"anything":{"at":"all"}}},
                  {"step_id":"FACE_LIVENESS","status":"PENDING",
                   "requirements":{"challenge_type":"x","confidence_threshold":70}}
                ]}
            """.trimIndent(),
        )

        // The session around it still decodes, which is the whole point.
        assertEquals(2, decoded.steps.size)
        val unsupported = assertIs<StepRequirements.Unsupported>(decoded.steps[0].requirements)
        assertEquals(WorkflowStepId("PROOF_OF_ADDRESS"), unsupported.stepId)
        assertIs<StepRequirements.FaceLiveness>(decoded.steps[1].requirements)
    }

    @Test
    fun `a known step with no requirements at all decodes as unsupported`() {
        val absent = session(
            """{"session_id":"s","current_step":0,"steps":[
                 {"step_id":"ID_VERIFICATION","status":"PENDING"}]}""",
        )
        val explicitNull = session(
            """{"session_id":"s","current_step":0,"steps":[
                 {"step_id":"ID_VERIFICATION","status":"PENDING","requirements":null}]}""",
        )

        assertIs<StepRequirements.Unsupported>(absent.steps.single().requirements)
        assertIs<StepRequirements.Unsupported>(explicitNull.steps.single().requirements)
    }

    @Test
    fun `a known step whose requirements will not read is a contract break`() {
        val error = assertFailsWith<DeepIDVException> {
            session(
                """{"session_id":"s","current_step":0,"steps":[
                     {"step_id":"ID_VERIFICATION","status":"PENDING",
                      "requirements":{"document":{"valid_id_types":["passport"]}}}]}""",
            )
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertTrue(error.message.contains("ID_VERIFICATION"), error.message)
    }

    @Test
    fun `absent and explicitly null optionals both read as null`() {
        val absent = session(
            """{"session_id":"s","steps":[]}""",
        )
        val nulls = session(
            """{"session_id":"s","expires_at":null,"current_step":null,"steps":[]}""",
        )

        assertNull(absent.expiresAt)
        assertNull(absent.currentStep)
        assertNull(nulls.expiresAt)
        assertNull(nulls.currentStep)
    }

    @Test
    fun `an unlimited attempt budget and a finished run both read as null`() {
        val decoded = state(
            """
                {"session_id":"s","status":"SUBMITTED","session_progress":"COMPLETED",
                 "current_step":null,"attempts_remaining":null,
                 "steps":[{"step_id":"ID_VERIFICATION","status":"COMPLETED",
                           "requirements":$idRequirements}]}
            """.trimIndent(),
        )

        assertNull(decoded.currentStep)
        assertNull(decoded.attemptsRemaining)
        assertNull(decoded.steps.single().failure)
        assertNull(decoded.sessionFailure)
        // Absent rather than null, and still defaulted rather than failing.
        assertEquals(0, decoded.steps.single().attempts)
    }

    @Test
    fun `a step failure is read as the typed failure and the raw reason is ignored`() {
        val decoded = state(
            """
                {"session_id":"s","status":"STARTED","session_progress":"STARTED",
                 "current_step":0,"attempts_remaining":0,
                 "steps":[{"step_id":"FACE_LIVENESS","status":"FAILED","attempts":3,
                           "failure_reason":"FACE_LIVENESS_NOT_PASSED",
                           "failure":{"code":"LIVENESS_FAILED","category":"LIVENESS",
                                      "user_action":"RETRY_LIVENESS","retryable":false,
                                      "message":"Liveness check failed"},
                           "requirements":{"challenge_type":"x","confidence_threshold":80}}]}
            """.trimIndent(),
        )

        assertEquals(
            WorkflowFailure(
                code = WorkflowFailure.Code.LIVENESS_FAILED,
                category = WorkflowFailure.Category.LIVENESS,
                userAction = WorkflowFailure.UserAction.RETRY_LIVENESS,
                isRetryable = false,
                message = "Liveness check failed",
            ),
            decoded.steps.single().failure,
        )
        assertEquals(WorkflowStepStatus.FAILED, decoded.steps.single().status)
        assertEquals(0, decoded.attemptsRemaining)
    }

    @Test
    fun `an unfamiliar session status rides through as its raw value`() {
        val decoded = state(
            """{"session_id":"s","status":"UNDER_REVIEW","session_progress":"STARTED",
                "current_step":0,"steps":[]}""",
        )

        assertEquals(SessionStatus("UNDER_REVIEW"), decoded.status)
        assertEquals("UNDER_REVIEW", decoded.status.value)
    }

    @Test
    fun `automatic decisions read as the public status`() {
        // iOS: automaticDecisionsReadAsThePublicStatus
        val statuses = listOf("AUTO_APPROVE", "DECLINED", "VERIFIED", "REJECTED", "SUBMITTED").map {
            state(
                """{"session_id":"s","status":"$it","session_progress":"STARTED",
                    "current_step":0,"steps":[]}""",
            ).status
        }

        assertEquals(
            listOf(
                SessionStatus.VERIFIED,
                SessionStatus.REJECTED,
                SessionStatus.VERIFIED,
                SessionStatus.REJECTED,
                SessionStatus.SUBMITTED,
            ),
            statuses,
        )
    }

    @Test
    fun `a value outside a closed set is a decode failure`() {
        val badProgress = assertFailsWith<DeepIDVException> {
            state(
                """{"session_id":"s","status":"STARTED","session_progress":"HALFWAY",
                    "current_step":0,"steps":[]}""",
            )
        }
        val badStepStatus = assertFailsWith<DeepIDVException> {
            session(
                """{"session_id":"s","current_step":0,"steps":[
                     {"step_id":"ID_VERIFICATION","status":"NEARLY"}]}""",
            )
        }

        assertEquals(DeepIDVException.Kind.API, badProgress.kind)
        assertEquals(DeepIDVException.Kind.API, badStepStatus.kind)
        assertTrue(badProgress.message.contains("HALFWAY"), badProgress.message)
    }

    @Test
    fun `the well known ids and statuses are the strings the server sends`() {
        assertEquals("ID_VERIFICATION", WorkflowStepId.ID_VERIFICATION.value)
        assertEquals("FACE_LIVENESS", WorkflowStepId.FACE_LIVENESS.value)
        assertEquals(WorkflowStepId("ID_VERIFICATION"), WorkflowStepId.ID_VERIFICATION)
        assertEquals("SUBMITTED", SessionStatus.SUBMITTED.value)
        assertEquals(SessionStatus("EXPIRED"), SessionStatus.EXPIRED)
    }

    @Test
    fun `unknown response fields are ignored rather than fought over`() {
        val decoded = state(
            """
                {"session_id":"s","status":"STARTED","session_progress":"STARTED",
                 "current_step":0,"reviewed_by":"someone",
                 "steps":[{"step_id":"FACE_LIVENESS","status":"PENDING","escalated":true,
                           "requirements":{"challenge_type":"x","confidence_threshold":80,
                                           "future_flag":true}}]}
            """.trimIndent(),
        )

        assertEquals(1, decoded.steps.size)
        assertIs<StepRequirements.FaceLiveness>(decoded.steps.single().requirements)
    }

    @Test
    fun `the whole state fixture decodes field for field`() {
        val decoded = state(executionStateBody)

        assertEquals("sess-1", decoded.sessionId)
        assertEquals(SessionStatus.STARTED, decoded.status)
        assertEquals(SessionProgress.STARTED, decoded.sessionProgress)
        assertEquals(2, decoded.attemptsRemaining)
        assertEquals(1, decoded.currentStep)
        assertEquals("2026-08-18T12:00:00Z", decoded.steps.first().startedAt)
    }
}
