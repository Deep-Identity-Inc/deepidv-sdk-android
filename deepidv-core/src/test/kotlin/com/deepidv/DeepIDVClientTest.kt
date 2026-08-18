@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv

import com.deepidv.internal.http.Echo
import com.deepidv.internal.http.HttpTransportStub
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
    fun `createLivenessSession routes through the injected transport`() = runTest {
        val transport = HttpTransportStub().enqueue(
            200,
            """
                {
                  "liveness_session_id": "sess-123",
                  "region": "us-east-1",
                  "credentials": {
                    "access_key_id": "ASIA123",
                    "secret_access_key": "shh",
                    "session_token": "token-abc",
                    "expiration": "2026-08-18T12:15:00Z"
                  },
                  "expires_at": "2026-08-18T12:15:00Z"
                }
            """.trimIndent(),
        )
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val session = client.createLivenessSession()

        assertEquals("sess-123", session.livenessSessionId)
        assertEquals(apiKey, transport.onlyRequest.headers["x-api-key"])
    }

    @Test
    fun `fetchLivenessResult routes through the injected transport`() = runTest {
        val transport = HttpTransportStub()
            .enqueue(200, """{"status":"SUCCEEDED","confidence":92.5,"passed":true}""")
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val result = client.fetchLivenessResult("sess-123", confidenceThreshold = 90)

        assertTrue(result.passed)
        assertTrue(
            transport.onlyRequest.url.endsWith(
                "/v1/face/liveness/sessions/sess-123/result?confidence_threshold=90",
            ),
            transport.onlyRequest.url,
        )
    }

    @Test
    fun `fetchLivenessResult rejects a threshold out of range before opening a socket`() = runTest {
        val transport = HttpTransportStub()
        val client = DeepIDVClient(DeepIDVConfig(apiKey = apiKey), transport)

        val error = assertFailsWith<DeepIDVException> {
            client.fetchLivenessResult("sess-123", confidenceThreshold = 0)
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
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
}
