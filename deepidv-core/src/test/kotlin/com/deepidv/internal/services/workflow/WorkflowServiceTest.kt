@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.internal.services.workflow

import com.deepidv.ApiErrorCode
import com.deepidv.ConflictInfo
import com.deepidv.DeepIDVException
import com.deepidv.IdVerificationSubmission
import com.deepidv.InternalDeepIDVApi
import com.deepidv.SessionProgress
import com.deepidv.SessionStatus
import com.deepidv.SessionUploadSlot
import com.deepidv.StepRequirements
import com.deepidv.WorkflowDocumentSlot
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowStepId
import com.deepidv.WorkflowStepStatus
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpResponse
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.services.workflow.steps.completeFaceLiveness
import com.deepidv.internal.services.workflow.steps.startFaceLiveness
import com.deepidv.internal.services.workflow.steps.submitIdVerification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest

class WorkflowServiceTest {

    // MARK: create

    @Test
    fun `creating a session posts the flattened user to the workflow path`() = runTest {
        val transport = HttpTransportStub().enqueue(200, createSessionBody)

        transport.workflowService().createSession("wf-42", testUser, expiresInHours = 24)

        val request = transport.onlyRequest
        assertEquals(HttpMethod.POST, request.method)
        assertTrue(request.url.endsWith("/v1/workflows/wf-42/sessions"), request.url)

        val body = request.body!!.decodeToString()
        assertTrue(body.contains(""""email":"ada@example.com""""), body)
        assertTrue(body.contains(""""first_name":"Ada""""), body)
        assertTrue(body.contains(""""last_name":"Lovelace""""), body)
        assertTrue(body.contains(""""phone":"+15555550123""""), body)
        assertTrue(body.contains(""""expires_in_hours":24"""), body)
    }

    @Test
    fun `absent optionals are omitted from the create body rather than sent as null`() = runTest {
        val transport = HttpTransportStub().enqueue(200, createSessionBody)

        transport.workflowService().createSession("wf-42", testUser)

        val body = transport.onlyRequest.body!!.decodeToString()
        assertTrue(!body.contains("external_id"), body)
        assertTrue(!body.contains("expires_in_hours"), body)
    }

    @Test
    fun `a user without a phone omits it from the create body`() = runTest {
        // iOS: createSessionOmitsPhoneWhenNil / workflowUserOmitsNilPhone
        val transport = HttpTransportStub().enqueue(200, createSessionBody)

        transport.workflowService().createSession("wf-42", testUser.copy(phone = null))

        val body = kotlinx.serialization.json.Json.parseToJsonElement(
            transport.onlyRequest.body!!.decodeToString(),
        ) as kotlinx.serialization.json.JsonObject
        assertTrue("phone" !in body, body.toString())
        assertTrue("email" in body, body.toString())
    }

    @Test
    fun `an external id rides along when the caller supplied one`() = runTest {
        val transport = HttpTransportStub().enqueue(200, createSessionBody)

        transport.workflowService()
            .createSession("wf-42", testUser.copy(externalId = "cust-9"))

        assertTrue(
            transport.onlyRequest.body!!.decodeToString().contains(""""external_id":"cust-9""""),
        )
    }

    @Test
    fun `the created session decodes with its plan and requirements`() = runTest {
        val transport = HttpTransportStub().enqueue(200, createSessionBody)

        val session = transport.workflowService().createSession("wf-42", testUser)

        assertEquals("sess-1", session.sessionId)
        assertEquals("2026-08-19T12:00:00Z", session.expiresAt)
        assertEquals(0, session.currentStep)
        assertEquals(
            listOf(WorkflowStepId.ID_VERIFICATION, WorkflowStepId.FACE_LIVENESS),
            session.steps.map { it.stepId },
        )
        assertEquals(WorkflowStepStatus.PENDING, session.steps.first().status)

        val documents = assertIs<StepRequirements.IdVerification>(session.steps.first().requirements)
        assertEquals(listOf("passport"), documents.document.frontOnlyDocumentTypes)
        assertEquals(
            listOf("passport", "drivers-license", "id-card"),
            documents.document.validIdTypes,
        )
        assertTrue(documents.face.faceFrontPhotoOnly)

        val liveness = assertIs<StepRequirements.FaceLiveness>(session.steps[1].requirements)
        assertEquals(80, liveness.confidenceThreshold)
    }

    @Test
    fun `a workflow id is url encoded into the path`() = runTest {
        val transport = HttpTransportStub().enqueue(200, createSessionBody)

        transport.workflowService().createSession("wf 42/live", testUser)

        assertTrue(
            transport.onlyRequest.url.endsWith("/v1/workflows/wf%2042%2Flive/sessions"),
            transport.onlyRequest.url,
        )
    }

    // MARK: state

    @Test
    fun `fetching state gets the workflow path and decodes the run`() = runTest {
        val transport = HttpTransportStub().enqueue(200, executionStateBody)

        val state = transport.workflowService().fetchState("sess-1")

        val request = transport.onlyRequest
        assertEquals(HttpMethod.GET, request.method)
        assertTrue(request.url.endsWith("/v1/sessions/sess-1/workflow"), request.url)

        assertEquals("sess-1", state.sessionId)
        assertEquals(SessionStatus.STARTED, state.status)
        assertEquals(SessionProgress.STARTED, state.sessionProgress)
        assertEquals(1, state.currentStep)
        assertEquals(2, state.attemptsRemaining)
        assertEquals(1, state.steps.first().attempts)
        assertEquals("2026-08-18T12:01:00Z", state.steps.first().completedAt)
        assertNull(state.steps.first().failure)
        assertNull(state.steps[1].startedAt)
    }

    // MARK: start

    @Test
    fun `starting a run posts an empty body and decodes with the state model`() = runTest {
        val transport = HttpTransportStub().enqueue(200, executionStateBody)

        val state = transport.workflowService().startRun("sess-1")

        val request = transport.onlyRequest
        assertEquals(HttpMethod.POST, request.method)
        assertTrue(request.url.endsWith("/v1/sessions/sess-1/workflow/start"), request.url)
        assertEquals("{}", request.body?.decodeToString())
        assertEquals(1, state.currentStep)
    }

    @Test
    fun `a session that cannot be taken over surfaces as a terminal conflict`() = runTest {
        val transport = HttpTransportStub().enqueue(409, conflictBody())

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService().startRun("sess-1")
        }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertNull(error.conflict?.currentStep)
        assertEquals(1, transport.callCount)
    }

    // MARK: resume

    // iOS: resumeRunReturnsStateForANonTerminalSessionWithOnlyAGet
    @Test
    fun `resumeRun returns the state of a non terminal session with only a GET`() = runTest {
        val rows = listOf(
            Triple("PENDING", "PENDING", Pair("PENDING", 0)),
            Triple("PENDING", "STARTED", Pair("IN_PROGRESS", 1)),
        )
        for ((status, progress, step) in rows) {
            val transport = HttpTransportStub()
                .enqueue(200, resumeStateBody(status, progress, step.first, step.second))

            val state = transport.workflowService().resumeRun("sess-1")

            assertEquals(1, transport.callCount)
            assertEquals(HttpMethod.GET, transport.onlyRequest.method)
            assertTrue(transport.onlyRequest.url.endsWith("/v1/sessions/sess-1/workflow"))
            assertEquals(0, state.currentStep)
            assertEquals(2, state.attemptsRemaining)
            assertEquals(step.second, state.steps[0].attempts)
        }
    }

    // iOS: resumeRunOnATerminalSessionThrowsSessionTerminal
    @Test
    fun `resumeRun on a terminal session throws session terminal`() = runTest {
        val rows = listOf(
            Triple("PENDING", "STARTED", "null"),
            Triple("PENDING", "COMPLETED", "0"),
            Triple("SUBMITTED", "STARTED", "0"),
            Triple("COMPLETED", "STARTED", "0"),
            Triple("FAILED", "STARTED", "0"),
            Triple("EXPIRED", "STARTED", "0"),
            Triple("VERIFIED", "STARTED", "0"),
            Triple("REJECTED", "STARTED", "0"),
        )
        for ((status, progress, currentStep) in rows) {
            val transport = HttpTransportStub()
                .enqueue(200, resumeStateBody(status, progress, currentStep = currentStep))

            val error = assertFailsWith<DeepIDVException> {
                transport.workflowService().resumeRun("sess-1")
            }

            assertEquals(DeepIDVException.Kind.CONFLICT, error.kind, status)
            assertEquals(ApiErrorCode.SESSION_TERMINAL, error.apiCode)
            assertEquals(ConflictInfo(null, null, null), error.conflict)
            assertNull(error.status)
            assertNull(error.rawResponse)
            assertEquals(1, transport.callCount)
        }
    }

    // Review Focus 2
    @Test
    fun `a session the server auto-approved cannot be resumed`() = runTest {
        for (raw in listOf("AUTO_APPROVE", "DECLINED")) {
            val transport = HttpTransportStub()
                .enqueue(200, resumeStateBody(raw, "STARTED"))

            val error = assertFailsWith<DeepIDVException> {
                transport.workflowService().resumeRun("sess-1")
            }

            assertEquals(ApiErrorCode.SESSION_TERMINAL, error.apiCode, raw)
        }
    }

    // iOS: resumeRunPropagatesNotFound
    @Test
    fun `resumeRun propagates not found`() = runTest {
        val transport = HttpTransportStub().enqueue(
            404,
            """{"error":"No execution state.","code":"EXECUTION_STATE_NOT_FOUND"}""",
        )

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService().resumeRun("sess-1")
        }

        assertEquals(DeepIDVException.Kind.NOT_FOUND, error.kind)
        assertEquals(ApiErrorCode.EXECUTION_STATE_NOT_FOUND, error.apiCode)
    }

    // MARK: local validation

    @Test
    fun `blank ids are rejected before anything is sent`() = runTest {
        val transport = HttpTransportStub()
        val service = transport.workflowService()

        val errors = listOf(
            assertFailsWith<DeepIDVException> { service.createSession("  ", testUser) },
            assertFailsWith<DeepIDVException> { service.fetchState("") },
            assertFailsWith<DeepIDVException> { service.startRun(" ") },
            assertFailsWith<DeepIDVException> {
                service.submitIdVerification("", submission())
            },
            assertFailsWith<DeepIDVException> { service.startFaceLiveness("") },
            assertFailsWith<DeepIDVException> { service.completeFaceLiveness("") },
        )

        errors.forEach { assertEquals(DeepIDVException.Kind.VALIDATION, it.kind) }
        assertEquals(0, transport.callCount)
    }

    // MARK: id verification submit

    @Test
    fun `submitting id verification posts the slot keyed uploads to the step path`() = runTest {
        val transport = HttpTransportStub().enqueue(200, idVerificationEnvelope)

        val result = transport.workflowService().submitIdVerification("sess-1", submission())

        val request = transport.onlyRequest
        assertEquals(HttpMethod.POST, request.method)
        assertTrue(request.url.endsWith("/v1/sessions/sess-1/steps/ID_VERIFICATION"), request.url)

        val body = request.body!!.decodeToString()
        assertTrue(body.contains(""""document_type":"passport""""), body)
        assertTrue(body.contains(""""id_front":"key-front""""), body)
        assertTrue(body.contains(""""selfie_front":"key-selfie""""), body)
        assertTrue(!body.contains("secondary_document_type"), body)
        assertTrue(!body.contains("tertiary_document_type"), body)

        assertEquals(WorkflowStepId.ID_VERIFICATION, result.stepId)
        assertEquals(WorkflowStepStatus.COMPLETED, result.stepStatus)
        assertEquals(1, result.currentStep)
        assertEquals(2, result.attemptsRemaining)
        assertEquals(SessionStatus.STARTED, result.sessionStatus)
        assertEquals(SessionProgress.STARTED, result.sessionProgress)
        assertNull(result.failure)
        assertNull(result.sessionFailure)
    }

    @Test
    fun `secondary and tertiary documents ride along when they were captured`() = runTest {
        val transport = HttpTransportStub().enqueue(200, idVerificationEnvelope)

        transport.workflowService().submitIdVerification(
            "sess-1",
            submission().copy(
                secondaryDocumentType = "id-card",
                tertiaryDocumentType = "drivers-license",
                uploads = mapOf(
                    SessionUploadSlot.ID_FRONT to "key-front",
                    SessionUploadSlot.SECONDARY_ID_FRONT to "key-second",
                    SessionUploadSlot.TERTIARY_ID_BACK to "key-third-back",
                    SessionUploadSlot.SELFIE_FRONT to "key-selfie",
                ),
            ),
        )

        val body = transport.onlyRequest.body!!.decodeToString()
        assertTrue(body.contains(""""secondary_document_type":"id-card""""), body)
        assertTrue(body.contains(""""tertiary_document_type":"drivers-license""""), body)
        assertTrue(body.contains(""""secondary_id_front":"key-second""""), body)
        assertTrue(body.contains(""""tertiary_id_back":"key-third-back""""), body)
    }

    @Test
    fun `a failed attempt comes back as a result rather than an error`() = runTest {
        val transport = HttpTransportStub().enqueue(
            200,
            """
                {"step_id":"ID_VERIFICATION","step_status":"IN_PROGRESS",
                 "failure_reason":"DOCUMENT_UNREADABLE","current_step":0,
                 "failure":{"code":"ID_TEXT_NOT_READABLE","category":"DOCUMENT",
                            "user_action":"RETAKE_DOCUMENT","retryable":true,"slot":"PRIMARY",
                            "message":"m"},
                 "attempts_remaining":1,"session_status":"STARTED","session_progress":"STARTED"}
            """.trimIndent(),
        )

        val result = transport.workflowService().submitIdVerification("sess-1", submission())

        assertEquals(WorkflowStepStatus.IN_PROGRESS, result.stepStatus)
        assertEquals(WorkflowFailure.Code.ID_TEXT_NOT_READABLE, result.failure?.code)
        assertEquals(WorkflowDocumentSlot.PRIMARY, result.failure?.slot)
        assertEquals(1, result.attemptsRemaining)
    }

    // MARK: liveness start

    @Test
    fun `starting liveness posts the start action and decodes the spread session`() = runTest {
        val transport = HttpTransportStub().enqueue(200, livenessStartEnvelope)

        val result = transport.workflowService().startFaceLiveness("sess-1")

        val request = transport.onlyRequest
        assertTrue(request.url.endsWith("/v1/sessions/sess-1/steps/FACE_LIVENESS"), request.url)
        assertEquals("""{"action":"start"}""", request.body!!.decodeToString())

        assertEquals(WorkflowStepStatus.IN_PROGRESS, result.stepStatus)
        assertEquals("live-1", result.payload.liveness.livenessSessionId)
        assertEquals("us-east-1", result.payload.liveness.region)
        assertEquals("token-abc", result.payload.liveness.credentials.sessionToken)
    }

    @Test
    fun `a start payload with no credentials is a decode failure`() = runTest {
        val transport = HttpTransportStub().enqueue(
            200,
            """
                {"step_id":"FACE_LIVENESS","step_status":"IN_PROGRESS","current_step":1,
                 "session_status":"STARTED","session_progress":"STARTED",
                 "liveness":{"liveness_session_id":"live-1","expires_at":"2026-08-18T12:15:00Z"}}
            """.trimIndent(),
        )

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService().startFaceLiveness("sess-1")
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
    }

    // MARK: liveness complete

    @Test
    fun `completing liveness posts the complete action and decodes the verdict`() = runTest {
        val transport = HttpTransportStub().enqueue(200, livenessCompleteEnvelope())

        val result = transport.workflowService().completeFaceLiveness("sess-1")

        assertEquals("""{"action":"complete"}""", transport.onlyRequest.body!!.decodeToString())
        assertTrue(result.payload.liveness.passed)
        assertEquals(93.5, result.payload.liveness.confidence)
        assertEquals("SUCCEEDED", result.payload.liveness.status)
        assertNull(result.currentStep)
        assertEquals(SessionStatus.SUBMITTED, result.sessionStatus)
        assertEquals(SessionProgress.COMPLETED, result.sessionProgress)
    }

    @Test
    fun `a verdict that went against the person is returned rather than thrown`() = runTest {
        val transport = HttpTransportStub().enqueue(
            200,
            livenessCompleteEnvelope(
                passed = false,
                stepStatus = "IN_PROGRESS",
                currentStep = "1",
                attemptsRemaining = "1",
                failureReason = "FACE_LIVENESS_NOT_PASSED",
                failure = """{"code":"LIVENESS_FAILED","category":"LIVENESS",
                    "user_action":"RETRY_LIVENESS","retryable":true,"message":"m"}""",
            ),
        )

        val result = transport.workflowService().completeFaceLiveness("sess-1")

        assertTrue(!result.payload.liveness.passed)
        assertEquals(WorkflowFailure.Code.LIVENESS_FAILED, result.failure?.code)
        assertEquals(WorkflowFailure.UserAction.RETRY_LIVENESS, result.failure?.userAction)
        assertEquals(1, result.attemptsRemaining)
    }

    @Test
    fun `a not ready conflict is re-submitted after the poll interval`() = runTest {
        val sleeper = RecordingSleeper()
        val transport = HttpTransportStub()
            .enqueue(409, conflictBody("1", "FACE_LIVENESS", "FACE_LIVENESS_RESULT_NOT_READY"))
            .enqueue(409, conflictBody("1", "FACE_LIVENESS", "FACE_LIVENESS_RESULT_NOT_READY"))
            .enqueue(200, livenessCompleteEnvelope())

        val result = transport.workflowService(sleeper).completeFaceLiveness("sess-1")

        assertTrue(result.payload.liveness.passed)
        assertEquals(3, transport.callCount)
        assertEquals(listOf(1.5.seconds, 1.5.seconds), sleeper.sleeps)
    }

    @Test
    fun `a result that never arrives gives up at the cap`() = runTest {
        val sleeper = RecordingSleeper()
        val transport = HttpTransportStub().apply {
            fallback = {
                HttpResponse(
                    status = 409,
                    headers = emptyMap(),
                    body = conflictBody("1", "FACE_LIVENESS", "FACE_LIVENESS_RESULT_NOT_READY")
                        .encodeToByteArray(),
                )
            }
        }

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService(sleeper).completeFaceLiveness("sess-1")
        }

        assertEquals(DeepIDVException.Kind.TIMEOUT, error.kind)
        assertTrue(error.message.contains("20s"), error.message)
        // The last wait that would overrun the cap is never taken.
        assertEquals(13, sleeper.sleeps.size)
        assertEquals(14, transport.callCount)
    }

    @Test
    fun `every other conflict surfaces immediately`() = runTest {
        val sleeper = RecordingSleeper()
        val transport = HttpTransportStub()
            .enqueue(409, conflictBody("1", "FACE_LIVENESS", "FACE_LIVENESS_NOT_STARTED"))

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService(sleeper).completeFaceLiveness("sess-1")
        }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertEquals("FACE_LIVENESS_NOT_STARTED", error.conflict?.failureReason)
        assertEquals(1, transport.callCount)
        assertTrue(sleeper.sleeps.isEmpty())
    }

    @Test
    fun `a step the server cannot run surfaces as an api error`() = runTest {
        val transport = HttpTransportStub().enqueue(501, """{"message":"not runnable"}""")

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService().submitIdVerification("sess-1", submission())
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals(501, error.status)
    }

    private fun submission() = IdVerificationSubmission(
        documentType = "passport",
        uploads = mapOf(
            SessionUploadSlot.ID_FRONT to "key-front",
            SessionUploadSlot.SELFIE_FRONT to "key-selfie",
        ),
    )
}
