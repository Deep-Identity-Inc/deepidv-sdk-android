package com.deepidv

import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.workflow.StepEnvelopeWire
import com.deepidv.internal.models.workflow.WorkflowExecutionStateWire
import com.deepidv.internal.models.workflow.decodeStepShape
import com.deepidv.internal.models.workflow.toResult
import com.deepidv.internal.models.workflow.toState
import com.deepidv.internal.models.workflow.toWorkflowFailure
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private fun decodeFailure(json: String): WorkflowFailure =
    DeepIDVJson.parseToJsonElement(json).toWorkflowFailure()!!

private fun decodeState(json: String): WorkflowExecutionState =
    DeepIDVJson.decodeFromString<WorkflowExecutionStateWire>(json).toState()

private fun decodeSubmission(json: String): StepSubmissionResult<EmptyStepPayload> {
    val obj = DeepIDVJson.parseToJsonElement(json).jsonObject
    return decodeStepShape<StepEnvelopeWire>(obj, "x").toResult(EmptyStepPayload)
}

private fun stateJSON(failure: String?, sessionFailure: String?): String {
    val failureField = failure?.let { "\"failure\": $it," } ?: ""
    val sessionFailureField = sessionFailure?.let { "\"session_failure\": $it," } ?: ""
    return """
        {
          "session_id": "sess-1",
          "status": "FAILED",
          "session_progress": "COMPLETED",
          "current_step": null,
          $sessionFailureField
          "attempts_remaining": 0,
          "steps": [
            {
              "step_id": "FACE_LIVENESS",
              "status": "FAILED",
              "attempts": 3,
              $failureField
              "failure_reason": "FACE_LIVENESS_CHECK_FAILED",
              "requirements": {
                "challenge_type": "FaceMovementChallenge",
                "confidence_threshold": 70
              }
            }
          ]
        }
    """.trimIndent()
}

private val livenessFailedJSON = """
    {
      "code": "LIVENESS_FAILED",
      "category": "LIVENESS",
      "user_action": "RETRY_LIVENESS",
      "retryable": false,
      "slot": null,
      "message": "Liveness check failed"
    }
""".trimIndent()

class WorkflowFailureDecodingTest {

    // MARK: Failure object

    // iOS: everyKnownCodeDecodes
    @Test
    fun `every known code decodes`() {
        val rows = listOf(
            "ID_FACE_NOT_DETECTED" to WorkflowFailure.Code.ID_FACE_NOT_DETECTED,
            "ID_TEXT_NOT_READABLE" to WorkflowFailure.Code.ID_TEXT_NOT_READABLE,
            "DOCUMENT_TYPE_NOT_ACCEPTED" to WorkflowFailure.Code.DOCUMENT_TYPE_NOT_ACCEPTED,
            "DOCUMENT_TYPE_UNRECOGNIZED" to WorkflowFailure.Code.DOCUMENT_TYPE_UNRECOGNIZED,
            "DOCUMENT_TYPE_LOW_CONFIDENCE" to WorkflowFailure.Code.DOCUMENT_TYPE_LOW_CONFIDENCE,
            "SELFIE_FACE_NOT_DETECTED" to WorkflowFailure.Code.SELFIE_FACE_NOT_DETECTED,
            "SELFIE_MULTIPLE_FACES" to WorkflowFailure.Code.SELFIE_MULTIPLE_FACES,
            "SELFIE_ID_FACE_MISMATCH" to WorkflowFailure.Code.SELFIE_ID_FACE_MISMATCH,
            "LIVENESS_ID_MISMATCH" to WorkflowFailure.Code.LIVENESS_ID_MISMATCH,
            "LIVENESS_FAILED" to WorkflowFailure.Code.LIVENESS_FAILED,
            "UNKNOWN" to WorkflowFailure.Code.UNKNOWN,
        )
        assertEquals(11, rows.size)
        for ((wire, expected) in rows) {
            val failure = decodeFailure(
                """
                    {
                      "code": "$wire",
                      "category": "OTHER",
                      "user_action": "RETRY_STEP",
                      "retryable": true,
                      "slot": null,
                      "message": "m"
                    }
                """.trimIndent(),
            )
            assertEquals(expected, failure.code, wire)
        }
    }

    // iOS: fullFailureDecodesEveryField
    @Test
    fun `a full failure decodes every field`() {
        val failure = decodeFailure(
            """
                {
                  "code": "DOCUMENT_TYPE_NOT_ACCEPTED",
                  "category": "DOCUMENT",
                  "user_action": "USE_DIFFERENT_DOCUMENT",
                  "retryable": true,
                  "slot": "SECONDARY",
                  "message": "Document type is not accepted"
                }
            """.trimIndent(),
        )

        assertEquals(
            WorkflowFailure(
                code = WorkflowFailure.Code.DOCUMENT_TYPE_NOT_ACCEPTED,
                category = WorkflowFailure.Category.DOCUMENT,
                userAction = WorkflowFailure.UserAction.USE_DIFFERENT_DOCUMENT,
                isRetryable = true,
                slot = WorkflowDocumentSlot.SECONDARY,
                message = "Document type is not accepted",
            ),
            failure,
        )
    }

    // iOS: everyCategoryDecodes
    @Test
    fun `every category decodes`() {
        val rows = listOf(
            "DOCUMENT" to WorkflowFailure.Category.DOCUMENT,
            "SELFIE" to WorkflowFailure.Category.SELFIE,
            "FACE_MATCH" to WorkflowFailure.Category.FACE_MATCH,
            "LIVENESS" to WorkflowFailure.Category.LIVENESS,
            "OTHER" to WorkflowFailure.Category.OTHER,
        )
        for ((wire, expected) in rows) {
            val failure = decodeFailure(
                """{"code":"UNKNOWN","category":"$wire","user_action":"NONE","retryable":false,"message":"m"}""",
            )
            assertEquals(expected, failure.category, wire)
        }
    }

    // iOS: everyUserActionDecodes
    @Test
    fun `every user action decodes`() {
        val rows = listOf(
            "RETAKE_DOCUMENT" to WorkflowFailure.UserAction.RETAKE_DOCUMENT,
            "USE_DIFFERENT_DOCUMENT" to WorkflowFailure.UserAction.USE_DIFFERENT_DOCUMENT,
            "RETAKE_SELFIE" to WorkflowFailure.UserAction.RETAKE_SELFIE,
            "RETRY_LIVENESS" to WorkflowFailure.UserAction.RETRY_LIVENESS,
            "RETRY_STEP" to WorkflowFailure.UserAction.RETRY_STEP,
            "NONE" to WorkflowFailure.UserAction.NONE,
        )
        for ((wire, expected) in rows) {
            val failure = decodeFailure(
                """{"code":"UNKNOWN","category":"OTHER","user_action":"$wire","retryable":true,"message":"m"}""",
            )
            assertEquals(expected, failure.userAction, wire)
        }
    }

    // iOS: unknownCodeIsPreserved
    @Test
    fun `an unknown code is preserved`() {
        val failure = decodeFailure(
            """{"code":"ID_HOLOGRAM_MISSING","category":"DOCUMENT","user_action":"RETAKE_DOCUMENT","retryable":true,"slot":"PRIMARY","message":"m"}""",
        )

        assertEquals("ID_HOLOGRAM_MISSING", failure.code.value)
        assertNotEquals(WorkflowFailure.Code.UNKNOWN, failure.code)
        assertEquals(WorkflowFailure.UserAction.RETAKE_DOCUMENT, failure.userAction)
    }

    // iOS: unknownCategoryFallsBackToOther
    @Test
    fun `an unknown category falls back to other`() {
        val failure = decodeFailure(
            """{"code":"UNKNOWN","category":"ADDRESS","user_action":"RETRY_STEP","retryable":true,"message":"m"}""",
        )

        assertEquals(WorkflowFailure.Category.OTHER, failure.category)
    }

    // iOS: unknownUserActionFallsBackByRetryability
    @Test
    fun `an unknown user action falls back by retryability`() {
        val retryable = decodeFailure(
            """{"code":"UNKNOWN","category":"OTHER","user_action":"CALL_SUPPORT","retryable":true,"message":"m"}""",
        )
        assertEquals(WorkflowFailure.UserAction.RETRY_STEP, retryable.userAction)

        val exhausted = decodeFailure(
            """{"code":"UNKNOWN","category":"OTHER","user_action":"CALL_SUPPORT","retryable":false,"message":"m"}""",
        )
        assertEquals(WorkflowFailure.UserAction.NONE, exhausted.userAction)
    }

    // iOS: unknownSlotFallsBackToNil
    @Test
    fun `an unknown slot falls back to null`() {
        val failure = decodeFailure(
            """{"code":"UNKNOWN","category":"DOCUMENT","user_action":"RETAKE_DOCUMENT","retryable":true,"slot":"QUATERNARY","message":"m"}""",
        )

        assertNull(failure.slot)
    }

    // iOS: missingFieldsNeverFailTheDecode
    @Test
    fun `missing fields never fail the decode`() {
        val failure = decodeFailure("""{"code":"LIVENESS_FAILED"}""")

        assertEquals(WorkflowFailure.Code.LIVENESS_FAILED, failure.code)
        assertEquals(WorkflowFailure.Category.OTHER, failure.category)
        assertEquals(WorkflowFailure.UserAction.NONE, failure.userAction)
        assertEquals(false, failure.isRetryable)
        assertNull(failure.slot)
        assertEquals("", failure.message)
    }

    // Review Focus 1
    @Test
    fun `wrong-typed failure fields fall back instead of failing the read`() {
        val failure = decodeFailure(
            """{"code":42,"category":7,"user_action":true,"retryable":"yes","slot":1,"message":5}""",
        )

        assertEquals(WorkflowFailure.Code.UNKNOWN, failure.code)
        assertEquals(WorkflowFailure.Category.OTHER, failure.category)
        assertEquals(WorkflowFailure.UserAction.NONE, failure.userAction)
        assertEquals(false, failure.isRetryable)
        assertNull(failure.slot)
        assertEquals("", failure.message)
    }

    // Review Focus 1
    @Test
    fun `a failure that is not an object decodes as null`() {
        val state = decodeState(stateJSON(failure = "\"LIVENESS_FAILED\"", sessionFailure = null))

        assertNull(state.steps[0].failure)
        assertEquals(WorkflowStepStatus.FAILED, state.steps[0].status)
    }

    // MARK: On the execution state

    // iOS: stateDecodesStepFailureAndSessionFailure
    @Test
    fun `the state decodes the step failure and the session failure`() {
        val json = stateJSON(
            failure = livenessFailedJSON,
            sessionFailure = """
                {
                  "code": "ATTEMPTS_EXHAUSTED",
                  "step_id": "FACE_LIVENESS",
                  "failure": $livenessFailedJSON
                }
            """.trimIndent(),
        )

        val state = decodeState(json)

        val stepFailure = assertNotNull(state.steps[0].failure)
        assertEquals(WorkflowFailure.Code.LIVENESS_FAILED, stepFailure.code)
        assertEquals(WorkflowFailure.Category.LIVENESS, stepFailure.category)
        assertEquals(false, stepFailure.isRetryable)

        val sessionFailure = assertNotNull(state.sessionFailure)
        assertEquals(WorkflowSessionFailure.Code.ATTEMPTS_EXHAUSTED, sessionFailure.code)
        assertEquals(WorkflowStepId.FACE_LIVENESS, sessionFailure.stepId)
        assertEquals(stepFailure, sessionFailure.failure)

        val result = WorkflowRunResult.from(state)
        assertEquals(stepFailure, result.steps[0].failure)
        assertEquals(sessionFailure, result.sessionFailure)
    }

    // iOS: sessionFailureDecodesWithoutNestedFailure
    @Test
    fun `a session failure decodes without a nested failure`() {
        val json = stateJSON(
            failure = "null",
            sessionFailure = """{"code":"SESSION_EXPIRED","step_id":null,"failure":null}""",
        )

        val state = decodeState(json)

        assertNull(state.steps[0].failure)
        val sessionFailure = assertNotNull(state.sessionFailure)
        assertEquals(WorkflowSessionFailure.Code.SESSION_EXPIRED, sessionFailure.code)
        assertNull(sessionFailure.stepId)
        assertNull(sessionFailure.failure)
    }

    // iOS: unknownSessionFailureCodeIsPreserved
    @Test
    fun `an unknown session failure code is preserved`() {
        val json = stateJSON(failure = null, sessionFailure = """{"code":"OPERATOR_REJECTED"}""")

        val state = decodeState(json)

        assertEquals("OPERATOR_REJECTED", state.sessionFailure?.code?.value)
    }

    // Review Focus 1 (iOS is strict on session_failure.code)
    @Test
    fun `a session failure without a code fails the read`() {
        val json = stateJSON(failure = null, sessionFailure = """{"step_id":"X"}""")

        val error = assertFailsWith<DeepIDVException> { decodeState(json) }

        assertEquals(DeepIDVException.Kind.API, error.kind)
    }

    // iOS: nullAndAbsentFailureKeysBothDecodeAsNil
    @Test
    fun `null and absent failure keys both decode as null`() {
        val nulls = decodeState(stateJSON(failure = "null", sessionFailure = "null"))
        assertNull(nulls.steps[0].failure)
        assertNull(nulls.sessionFailure)

        val absent = decodeState(stateJSON(failure = null, sessionFailure = null))
        assertNull(absent.steps[0].failure)
        assertNull(absent.sessionFailure)
    }

    // MARK: On the step submission envelope

    // iOS: submissionDecodesFailureAndSessionFailure
    @Test
    fun `a submission decodes the failure and the session failure`() {
        val result = decodeSubmission(
            """
                {
                  "step_id": "ID_VERIFICATION",
                  "step_status": "FAILED",
                  "failure_reason": "FACE_MISMATCH",
                  "failure": {
                    "code": "SELFIE_ID_FACE_MISMATCH",
                    "category": "FACE_MATCH",
                    "user_action": "RETAKE_SELFIE",
                    "retryable": false,
                    "slot": null,
                    "message": "Selfie does not match the ID"
                  },
                  "session_failure": {
                    "code": "ATTEMPTS_EXHAUSTED",
                    "step_id": "ID_VERIFICATION",
                    "failure": null
                  },
                  "current_step": null,
                  "attempts_remaining": 0,
                  "session_status": "FAILED",
                  "session_progress": "COMPLETED"
                }
            """.trimIndent(),
        )

        assertEquals(WorkflowFailure.Code.SELFIE_ID_FACE_MISMATCH, result.failure?.code)
        assertEquals(WorkflowFailure.Category.FACE_MATCH, result.failure?.category)
        assertEquals(WorkflowFailure.UserAction.RETAKE_SELFIE, result.failure?.userAction)
        assertEquals(WorkflowSessionFailure.Code.ATTEMPTS_EXHAUSTED, result.sessionFailure?.code)
        assertEquals(WorkflowStepId.ID_VERIFICATION, result.sessionFailure?.stepId)
    }

    // iOS: submissionWithoutFailureKeysDecodesAsNil
    @Test
    fun `a submission without failure keys decodes as null`() {
        val result = decodeSubmission(
            """
                {
                  "step_id": "ID_VERIFICATION",
                  "step_status": "COMPLETED",
                  "current_step": 1,
                  "attempts_remaining": 2,
                  "session_status": "PENDING",
                  "session_progress": "STARTED"
                }
            """.trimIndent(),
        )

        assertNull(result.failure)
        assertNull(result.sessionFailure)
    }
}
