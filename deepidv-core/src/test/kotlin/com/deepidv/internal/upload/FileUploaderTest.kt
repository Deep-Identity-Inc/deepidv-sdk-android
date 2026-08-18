// testScheduler.currentTime is the only way to assert which timeout actually fired.
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.deepidv.internal.upload

import android.content.ContentResolver
import android.net.Uri
import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpResponse
import com.deepidv.internal.http.HttpTransport
import com.deepidv.internal.http.HttpTransportStub
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito

class FileUploaderTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val apiKey = "sk_live_super_secret_1234"
    private val slept = mutableListOf<Duration>()

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun config(
        timeout: Duration = 30.seconds,
        uploadTimeout: Duration = 120.seconds,
        maxRetries: Int = 3,
    ) = DeepIDVConfig(
        apiKey = apiKey,
        timeout = timeout,
        uploadTimeout = uploadTimeout,
        maxRetries = maxRetries,
        initialRetryDelay = 500.milliseconds,
    )

    private fun uploader(
        transport: HttpTransport,
        config: DeepIDVConfig = config(),
    ): FileUploader {
        val apiClient = ApiClient(
            config = config,
            transport = transport,
            sleeper = { slept += it },
            jitter = { 1.0 },
            now = { Instant.fromEpochMilliseconds(0) },
        )
        return FileUploader(
            config = config,
            apiClient = apiClient,
            transport = transport,
            sleeper = { slept += it },
            jitter = { 1.0 },
        )
    }

    private fun presignBody(count: Int): String {
        val entries = (0 until count).joinToString(",") { index ->
            """{"uploadUrl":"https://s3.example.com/upload/$index","fileKey":"key-$index"}"""
        }
        return """{"uploads":[$entries]}"""
    }

    /** A stub scripted with a presign reply followed by [putStatuses] for the PUTs. */
    private fun stub(uploadCount: Int, vararg putStatuses: Int): HttpTransportStub {
        val transport = HttpTransportStub().enqueue(200, presignBody(uploadCount))
        putStatuses.forEach { transport.enqueue(it, "") }
        return transport
    }

    // MARK: input normalization

    @Test
    fun `raw bytes are uploaded as given`() = runTest {
        val transport = stub(uploadCount = 1, 200)

        val keys = uploader(transport).upload(listOf(FileInput.Bytes(jpeg)))

        assertEquals(listOf("key-0"), keys)
        assertContentEquals(jpeg, transport.requests.last().body)
    }

    @Test
    fun `a file is read from disk`() = runTest {
        val file = temporaryFolder.newFile("scan.jpg").apply { writeBytes(jpeg) }
        val transport = stub(uploadCount = 1, 200)

        uploader(transport).upload(listOf(FileInput.File(file)))

        assertContentEquals(jpeg, transport.requests.last().body)
    }

    @Test
    fun `a content uri is read through its resolver`() = runTest {
        val uri = Mockito.mock(Uri::class.java)
        val resolver = Mockito.mock(ContentResolver::class.java)
        Mockito.`when`(resolver.openInputStream(uri)).thenReturn(ByteArrayInputStream(png))
        val transport = stub(uploadCount = 1, 200)

        uploader(transport).upload(listOf(FileInput.ContentUri(uri, resolver)))

        assertContentEquals(png, transport.requests.last().body)
        assertEquals("image/png", transport.requests.last().headers["Content-Type"])
    }

    @Test
    fun `a content uri that cannot be opened fails validation`() = runTest {
        val uri = Mockito.mock(Uri::class.java)
        val resolver = Mockito.mock(ContentResolver::class.java)
        Mockito.`when`(resolver.openInputStream(uri)).thenReturn(null)
        val transport = HttpTransportStub()

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.ContentUri(uri, resolver)))
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `raw base64 is decoded`() = runTest {
        val transport = stub(uploadCount = 1, 200)

        uploader(transport).upload(listOf(FileInput.Base64(Base64.Default.encode(jpeg))))

        assertContentEquals(jpeg, transport.requests.last().body)
    }

    @Test
    fun `a data url prefix is stripped before decoding`() = runTest {
        val dataUrl = "data:image/jpeg;base64,${Base64.Default.encode(jpeg)}"
        val transport = stub(uploadCount = 1, 200)

        uploader(transport).upload(listOf(FileInput.Base64(dataUrl)))

        assertContentEquals(jpeg, transport.requests.last().body)
    }

    @Test
    fun `invalid base64 fails before any request is sent`() = runTest {
        val transport = HttpTransportStub()

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.Base64("this is not base64!!")))
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `an unreadable file fails before any request is sent`() = runTest {
        val missing = File(temporaryFolder.root, "does-not-exist.jpg")
        val transport = HttpTransportStub()

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.File(missing)))
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `an empty batch fails before any request is sent`() = runTest {
        val transport = HttpTransportStub()

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(emptyList())
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `an empty input fails before any request is sent`() = runTest {
        val transport = HttpTransportStub()

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.Bytes(ByteArray(0))))
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `an oversized file fails before any request is sent`() = runTest {
        val oversized = ByteArray(15 * 1024 * 1024 + 1)
        jpeg.copyInto(oversized)
        val transport = HttpTransportStub()

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.Bytes(oversized)))
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertTrue(error.message.contains("15 MiB"))
        assertEquals(0, transport.callCount)
    }

    // MARK: content type detection

    @Test
    fun `jpeg and png are detected from their magic bytes`() {
        assertEquals("image/jpeg", detectContentType(jpeg))
        assertEquals("image/png", detectContentType(png))
    }

    @Test
    fun `a too-short or unrecognised file fails validation`() {
        val tooShort = assertFailsWith<DeepIDVException> { detectContentType(byteArrayOf(0xFF.toByte(), 0xD8.toByte())) }
        val unsupported = assertFailsWith<DeepIDVException> { detectContentType("GIF89a…".encodeToByteArray()) }

        assertEquals(DeepIDVException.Kind.VALIDATION, tooShort.kind)
        assertEquals(DeepIDVException.Kind.VALIDATION, unsupported.kind)
    }

    @Test
    fun `an explicit content type skips detection`() = runTest {
        val transport = stub(uploadCount = 1, 200)

        // Bytes that magic-byte detection would reject outright.
        uploader(transport).upload(
            inputs = listOf(FileInput.Bytes("not an image at all".encodeToByteArray())),
            contentType = "image/heic",
        )

        assertEquals("image/heic", transport.requests.last().headers["Content-Type"])
        assertTrue(
            transport.requests.first().body!!.decodeToString().contains(""""contentType":"image/heic""""),
        )
    }

    // MARK: presign call

    @Test
    fun `the presign request describes every file in one call`() = runTest {
        val transport = stub(uploadCount = 2, 200, 200)

        uploader(transport).upload(listOf(FileInput.Bytes(jpeg), FileInput.Bytes(png)))

        val presign = transport.requests.first()
        assertEquals(HttpMethod.POST, presign.method)
        assertEquals("https://api.deepidv.com/v1/upload/presign", presign.url)
        assertEquals(
            """{"files":[{"contentType":"image/jpeg","byteLength":${jpeg.size}},""" +
                """{"contentType":"image/png","byteLength":${png.size}}]}""",
            presign.body?.decodeToString(),
        )
    }

    @Test
    fun `file keys come back in input order`() = runTest {
        val transport = stub(uploadCount = 3, 200, 200, 200)

        val keys = uploader(transport).upload(
            listOf(FileInput.Bytes(jpeg), FileInput.Bytes(png), FileInput.Bytes(jpeg)),
        )

        assertEquals(listOf("key-0", "key-1", "key-2"), keys)
    }

    @Test
    fun `each file is put to its own presigned url`() = runTest {
        val transport = stub(uploadCount = 2, 200, 200)

        uploader(transport).upload(listOf(FileInput.Bytes(jpeg), FileInput.Bytes(png)))

        val puts = transport.requests.filter { it.method == HttpMethod.PUT }
        assertEquals(2, puts.size)
        assertContentEquals(
            jpeg,
            puts.single { it.url == "https://s3.example.com/upload/0" }.body,
        )
        assertContentEquals(
            png,
            puts.single { it.url == "https://s3.example.com/upload/1" }.body,
        )
    }

    @Test
    fun `too many presigned uploads is an api error`() = runTest {
        val transport = stub(uploadCount = 2, 200, 200)

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.Bytes(jpeg)))
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals("Presign returned 2 uploads for 1 files", error.message)
    }

    @Test
    fun `too few presigned uploads is an api error`() = runTest {
        val transport = stub(uploadCount = 1, 200)

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.Bytes(jpeg), FileInput.Bytes(png)))
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals("Presign returned 1 uploads for 2 files", error.message)
    }

    // MARK: S3 PUT rules

    @Test
    fun `nothing sdk-managed reaches s3`() = runTest {
        val transport = stub(uploadCount = 1, 200)

        uploader(transport).upload(listOf(FileInput.Bytes(jpeg)))

        val put = transport.requests.last()
        assertEquals(HttpMethod.PUT, put.method)
        assertEquals(mapOf("Content-Type" to "image/jpeg"), put.headers)
        assertFalse(put.headers.keys.any { it.equals("x-api-key", ignoreCase = true) })
        assertFalse(put.headers.keys.any { it.equals("Accept", ignoreCase = true) })
    }

    @Test
    fun `a put uses the upload timeout, not the api timeout`() = runTest {
        val transport = HttpTransport { request ->
            if (request.method == HttpMethod.POST) {
                HttpResponse(200, emptyMap(), presignBody(1).encodeToByteArray())
            } else {
                awaitCancellation()
            }
        }
        val config = config(timeout = 1.seconds, uploadTimeout = 10.seconds, maxRetries = 0)
        val start = testScheduler.currentTime

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport, config).upload(listOf(FileInput.Bytes(jpeg)))
        }

        assertEquals(DeepIDVException.Kind.TIMEOUT, error.kind)
        assertEquals(10_000L, testScheduler.currentTime - start)
    }

    @Test
    fun `an expired presigned url is not retried`() = runTest {
        val transport = stub(uploadCount = 1, 403, 403, 403, 403)

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.Bytes(jpeg)))
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals("upload_url_expired", error.code)
        assertEquals(403, error.status)
        assertEquals(2, transport.callCount)
    }

    @Test
    fun `a failing s3 server is retried and then succeeds`() = runTest {
        val transport = stub(uploadCount = 1, 500, 200)

        val keys = uploader(transport).upload(listOf(FileInput.Bytes(jpeg)))

        assertEquals(listOf("key-0"), keys)
        assertEquals(3, transport.callCount)
    }

    @Test
    fun `other s3 client errors are not retried`() = runTest {
        val transport = stub(uploadCount = 1, 404, 404, 404, 404)

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.Bytes(jpeg)))
        }

        assertEquals("upload_error", error.code)
        assertEquals(404, error.status)
        assertEquals(2, transport.callCount)
    }

    @Test
    fun `an s3 rejection carries the raw response`() = runTest {
        val s3Body = "<Error><Code>SignatureDoesNotMatch</Code></Error>"
        val transport = HttpTransportStub()
            .enqueue(200, presignBody(1))
            .enqueue(403, s3Body, headers = mapOf("X-Amz-Request-Id" to "req-1"))

        val error = assertFailsWith<DeepIDVException> {
            uploader(transport).upload(listOf(FileInput.Bytes(jpeg)))
        }

        val raw = error.rawResponse
        assertNotNull(raw)
        assertEquals(403, raw.status)
        assertEquals("req-1", raw.headers["x-amz-request-id"])
        assertEquals(s3Body, raw.body?.decodeToString())
    }
}
