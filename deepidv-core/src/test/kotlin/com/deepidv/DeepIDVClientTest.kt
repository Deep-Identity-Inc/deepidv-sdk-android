@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv

import com.deepidv.internal.http.Echo
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.services.workflow.createSessionBody
import com.deepidv.internal.services.workflow.executionStateBody
import com.deepidv.internal.services.workflow.idVerificationEnvelope
import com.deepidv.internal.services.workflow.resumeStateBody
import com.deepidv.internal.services.workflow.testUser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest

class DeepIDVClientTest {

    private val apiKey = "sk_live_super_secret_1234"

    @Test
    fun `the api key constructor applies the default config`() {
        val client = DeepIDVClient(apiKey = apiKey)

        assertEquals(DeepIDVConfig(apiKey = apiKey), client.config)
    }

    @Test
    fun `the config constructor keeps the config it was given`() {
        val config = DeepIDVConfig(
            apiKey = apiKey,
            baseUrl = "https://staging.deepidv.com",
            timeout = 5.seconds,
            maxRetries = 1,
        )

        assertEquals(config, DeepIDVClient(config).config)
    }

    @Test
    fun `the api client is built on the injected transport`() = runTest {
        val transport = HttpTransportStub().enqueue(200, """{"id":"abc","count":3}""")
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val echo = client.makeApiClient().get<Echo>("/v1/echo")

        assertSame(transport, client.makeApiClient().transport)
        assertEquals(Echo(id = "abc", count = 3), echo)
        assertEquals(apiKey, transport.onlyRequest.headers["x-api-key"])
    }

    @Test
    fun `the file uploader is built on the injected transport`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(200, """{"uploads":[{"uploadUrl":"https://s3.example.com/0","fileKey":"key-0"}]}""")
            .enqueue(200, "")
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

        val keys = client.makeFileUploader().upload(listOf(FileInput.Bytes(jpeg)))

        assertEquals(listOf("key-0"), keys)
        assertEquals(2, transport.callCount)
    }

    @Test
    fun `scanDocument rejects an unreadable input before opening a socket`() = runTest {
        val transport = HttpTransportStub()
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val error = assertFailsWith<DeepIDVException> {
            client.scanDocument(front = FileInput.Base64("not base64 %%%"))
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `verifyIdentity rejects an unreadable input before opening a socket`() = runTest {
        val transport = HttpTransportStub()
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val error = assertFailsWith<DeepIDVException> {
            client.verifyIdentity(
                documentFront = FileInput.Bytes(ByteArray(0)),
                selfie = FileInput.Bytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())),
            )
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `createWorkflowSession routes through the injected transport`() = runTest {
        val transport = HttpTransportStub().enqueue(200, createSessionBody)
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val session = client.createWorkflowSession(workflowId = "wf-42", user = testUser)

        assertEquals("sess-1", session.sessionId)
        assertEquals(2, session.steps.size)
        assertEquals(apiKey, transport.onlyRequest.headers["x-api-key"])
    }

    @Test
    fun `fetchWorkflowState routes through the injected transport`() = runTest {
        val transport = HttpTransportStub().enqueue(200, executionStateBody)
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val state = client.fetchWorkflowState("sess-1")

        assertEquals(1, state.currentStep)
        assertTrue(transport.onlyRequest.url.endsWith("/v1/sessions/sess-1/workflow"))
    }

    @Test
    fun `startWorkflowSession routes through the injected transport`() = runTest {
        val transport = HttpTransportStub().enqueue(200, executionStateBody)
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val state = client.startWorkflowSession("sess-1")

        assertEquals(SessionStatus.STARTED, state.status)
        assertTrue(transport.onlyRequest.url.endsWith("/v1/sessions/sess-1/workflow/start"))
    }

    @Test
    fun `resumeWorkflowSession routes through the injected transport`() = runTest {
        val transport = HttpTransportStub().enqueue(
            200,
            resumeStateBody(status = "PENDING", progress = "STARTED", stepStatus = "IN_PROGRESS", attempts = 1),
        )
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val state = client.resumeWorkflowSession("sess-1")

        assertEquals(0, state.currentStep)
        assertTrue(transport.onlyRequest.url.endsWith("/v1/sessions/sess-1/workflow"))
    }

    @Test
    fun `resumeWorkflowSession on a never-started session only reads its state`() = runTest {
        val transport = HttpTransportStub().enqueue(
            200,
            resumeStateBody(status = "PENDING", progress = "PENDING"),
        )
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val state = client.resumeWorkflowSession("sess-1")

        assertEquals(SessionStatus.PENDING, state.status)
        assertEquals(1, transport.callCount)
        assertEquals(HttpMethod.GET, transport.onlyRequest.method)
        assertTrue(transport.onlyRequest.url.endsWith("/v1/sessions/sess-1/workflow"))
        assertTrue(transport.requests.none { it.url.endsWith("/workflow/start") })
    }

    @Test
    fun `the opt-in step methods route through the injected transport`() = runTest {
        val submitted = HttpTransportStub().enqueue(200, idVerificationEnvelope)
        fun client(transport: HttpTransportStub) =
            DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val idResult = client(submitted).submitIdVerificationStep(
            sessionId = "sess-1",
            submission = IdVerificationSubmission(
                documentType = "passport",
                uploads = mapOf(SessionUploadSlot.ID_FRONT to "key-front"),
            ),
        )

        assertEquals(WorkflowStepId.ID_VERIFICATION, idResult.stepId)
        assertTrue(
            submitted.onlyRequest.url.endsWith("/v1/sessions/sess-1/steps/ID_VERIFICATION"),
            submitted.onlyRequest.url,
        )
    }

    @Test
    fun `uploadSessionFiles routes through the injected transport`() = runTest {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val transport = HttpTransportStub()
            .enqueue(
                200,
                """{"signed_urls":[{"file_key":"key-1","upload_type":"id_front","upload_url":"https://s3.example.com/0"}]}""",
            )
            .enqueue(200, "")
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val keys = client.uploadSessionFiles(
            sessionId = "sess-1",
            files = mapOf(SessionUploadSlot.ID_FRONT to FileInput.Bytes(jpeg)),
        )

        assertEquals(mapOf(SessionUploadSlot.ID_FRONT to "key-1"), keys)
        assertEquals(2, transport.callCount)
    }
}
