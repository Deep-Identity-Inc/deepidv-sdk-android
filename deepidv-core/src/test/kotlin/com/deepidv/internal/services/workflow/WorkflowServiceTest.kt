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
import com.deepidv.classifier.CaptureClassificationPayload
import com.deepidv.classifier.CaptureTrigger
import com.deepidv.classifier.CaptureTrust
import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DocumentTier
import com.deepidv.classifier.ExtraFrameSlot
import com.deepidv.classifier.TierCaptureClassification
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpResponse
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.services.workflow.steps.submitIdVerification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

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

        val body = Json.parseToJsonElement(transport.onlyRequest.body!!.decodeToString()) as JsonObject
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

    // Review Focus 1, envelope path: a malformed `failure` never fails the submission it rides in.
    @Test
    fun `a malformed failure in a step submission decodes leniently instead of failing it`() = runTest {
        fun envelope(failure: String) = """
            {"step_id":"ID_VERIFICATION","step_status":"IN_PROGRESS","current_step":0,
             "failure":$failure,
             "attempts_remaining":1,"session_status":"STARTED","session_progress":"STARTED"}
        """.trimIndent()
        val transport = HttpTransportStub()
            .enqueue(200, envelope(""""X""""))
            .enqueue(200, envelope("""{"code":42,"retryable":"yes"}"""))

        val notAnObject = transport.workflowService().submitIdVerification("sess-1", submission())
        val wrongTypes = transport.workflowService().submitIdVerification("sess-1", submission())

        assertEquals(WorkflowStepStatus.IN_PROGRESS, notAnObject.stepStatus)
        assertNull(notAnObject.failure)
        assertEquals(WorkflowFailure.Code.UNKNOWN, wrongTypes.failure?.code)
        assertEquals(false, wrongTypes.failure?.isRetryable)
        assertEquals(WorkflowFailure.UserAction.NONE, wrongTypes.failure?.userAction)
    }

    // Review Focus 2, envelope path: the AI auto-approval status reads as VERIFIED mid-run.
    @Test
    fun `an AUTO_APPROVE session status in a step submission maps to verified`() = runTest {
        val transport = HttpTransportStub().enqueue(
            200,
            """
                {"step_id":"ID_VERIFICATION","step_status":"COMPLETED","current_step":1,
                 "attempts_remaining":2,"session_status":"AUTO_APPROVE","session_progress":"COMPLETED"}
            """.trimIndent(),
        )

        val result = transport.workflowService().submitIdVerification("sess-1", submission())

        assertEquals(SessionStatus.VERIFIED, result.sessionStatus)
    }

    // MARK: submitIdVerification fallback

    @Test
    fun `a validation rejection of classifier fields resubmits once without them`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(400, """{"message":"unknown field capture_classification"}""")
            .enqueue(200, idVerificationEnvelope)

        val result = transport.workflowService().submitIdVerification("sess-1", classifiedSubmission())

        assertEquals(WorkflowStepStatus.COMPLETED, result.stepStatus)
        assertEquals(2, transport.requests.size)
        val first = transport.requests[0].body!!.decodeToString()
        val second = transport.requests[1].body!!.decodeToString()
        assertTrue(first.contains("capture_classification"), first)
        assertTrue(!second.contains("capture_classification"), second)
        assertTrue(!second.contains("extra_frame_uploads"), second)
        assertTrue(second.contains(""""id_front":"key-front""""), second)
    }

    @Test
    fun `a validation rejection without classifier fields is not resubmitted`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(400, """{"message":"bad"}""")
            .enqueue(200, idVerificationEnvelope)

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService().submitIdVerification("sess-1", submission())
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun `a non-validation failure with classifier fields is not resubmitted`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(409, """{"error":"Session is closed"}""")
            .enqueue(200, idVerificationEnvelope)

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService().submitIdVerification("sess-1", classifiedSubmission())
        }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun `a second validation rejection surfaces`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(400, """{"message":"first"}""")
            .enqueue(400, """{"message":"second"}""")
            .enqueue(200, idVerificationEnvelope)

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService().submitIdVerification("sess-1", classifiedSubmission())
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun `classifier fields go out beside uploads`() = runTest {
        val transport = HttpTransportStub().enqueue(200, idVerificationEnvelope)

        transport.workflowService().submitIdVerification("sess-1", classifiedSubmission())

        val body = DeepIDVJson.parseToJsonElement(transport.onlyRequest.body!!.decodeToString()).jsonObject
        val classification = body.getValue("capture_classification").jsonObject
        assertEquals(setOf("primary"), classification.keys)
        assertEquals(
            DeepIDVJson.parseToJsonElement("""{"id_front_extra_1":"key-x1"}"""),
            body["extra_frame_uploads"],
        )
        assertEquals(setOf("id_front", "selfie_front"), body.getValue("uploads").jsonObject.keys)
    }

    // MARK: liveness start

    @Test
    fun `a step the server cannot run surfaces as an api error`() = runTest {
        val transport = HttpTransportStub().enqueue(501, """{"message":"not runnable"}""")

        val error = assertFailsWith<DeepIDVException> {
            transport.workflowService().submitIdVerification("sess-1", submission())
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals(501, error.status)
    }

    private fun classifiedSubmission() = submission().withClassifierFields(
        CaptureClassificationPayload().recordFront(
            DocumentTier.PRIMARY,
            TierCaptureClassification.of(
                documentType = "gb_dvla_dl",
                trust = CaptureTrust.API,
                confidence = 0.91,
                top3 = listOf(DetectAnswer.Candidate("gb_dvla_dl", 0.91)),
                votes = 4,
                captureMode = CaptureTrigger.AUTO,
                modelVersion = "m-test",
                captureRotation = 0,
            ),
        ),
        mapOf(ExtraFrameSlot.ID_FRONT_1 to "key-x1"),
    )

    private fun submission() = IdVerificationSubmission(
        documentType = "passport",
        uploads = mapOf(
            SessionUploadSlot.ID_FRONT to "key-front",
            SessionUploadSlot.SELFIE_FRONT to "key-selfie",
        ),
    )
}
