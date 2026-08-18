package com.deepidv

import com.deepidv.internal.http.Echo
import com.deepidv.internal.http.HttpTransportStub
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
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
}
