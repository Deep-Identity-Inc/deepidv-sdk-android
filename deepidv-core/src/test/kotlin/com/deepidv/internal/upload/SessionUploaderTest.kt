package com.deepidv.internal.upload

import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.SessionUploadSlot
import com.deepidv.classifier.ExtraFrameSlot
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpRequest
import com.deepidv.internal.http.HttpResponse
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.services.UPLOAD_HOST
import com.deepidv.internal.services.jpegBytes
import com.deepidv.internal.services.testConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

private const val UPLOADS_PATH = "/v1/sessions/sess-1/uploads"

private val pngBytes: ByteArray
    get() = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)

/** The slots a presign body asked for, in the order it asked for them. */
private fun uploadTypes(body: String): List<String> =
    Regex("\"upload_type\"\\s*:\\s*\"([a-z0-9_]+)\"").findAll(body).map { it.groupValues[1] }.toList()

private fun signedUrls(slots: List<String>): String {
    val entries = slots.joinToString(",") { slot ->
        """{"file_key":"key-$slot","upload_type":"$slot","upload_url":"$UPLOAD_HOST/$slot"}"""
    }
    return """{"signed_urls":[$entries]}"""
}

/**
 * A presign that echoes back one signed URL per requested slot, and an S3 that
 * accepts whatever it is handed. Routed by URL rather than queued in order,
 * because the PUTs run in parallel and a positional script would depend on which
 * one happened to finish first.
 */
private fun sessionUploadStub(
    presign: (List<String>) -> HttpResponse = { slots ->
        HttpResponse(200, emptyMap(), signedUrls(slots).encodeToByteArray())
    },
    put: (HttpRequest) -> HttpResponse = { HttpResponse(200, emptyMap(), null) },
): HttpTransportStub = HttpTransportStub().apply {
    fallback = { request ->
        when {
            request.url.endsWith(UPLOADS_PATH) ->
                presign(uploadTypes(request.body!!.decodeToString()))

            request.url.startsWith(UPLOAD_HOST) -> put(request)

            else -> HttpResponse(404, emptyMap(), null)
        }
    }
}

private fun HttpTransportStub.uploader(config: DeepIDVConfig = testConfig()) = SessionUploader(
    api = ApiClient(config = config, transport = this),
    putClient = PresignedPutClient(
        config = config,
        transport = this,
        sleeper = {},
        jitter = { 1.0 },
    ),
)

class SessionUploaderTest {

    private val files = mapOf(
        SessionUploadSlot.ID_FRONT to FileInput.Bytes(jpegBytes),
        SessionUploadSlot.ID_BACK to FileInput.Bytes(jpegBytes),
        SessionUploadSlot.SELFIE_FRONT to FileInput.Bytes(pngBytes),
    )

    @Test
    fun `the presign names every slot in snake case with a matching extension`() = runTest {
        val transport = sessionUploadStub()

        transport.uploader().upload("sess-1", files)

        val request = transport.requests.single { it.url.endsWith(UPLOADS_PATH) }
        assertEquals(HttpMethod.POST, request.method)

        val body = request.body!!.decodeToString()
        assertTrue(body.contains(""""upload_type":"id_front""""), body)
        assertTrue(body.contains(""""upload_type":"id_back""""), body)
        assertTrue(body.contains(""""upload_type":"selfie_front""""), body)
        assertTrue(body.contains(""""file_name":"id_front.jpg""""), body)
        assertTrue(body.contains(""""content_type":"image/jpeg""""), body)
        // The extension follows the magic bytes, not the slot.
        assertTrue(body.contains(""""file_name":"selfie_front.png""""), body)
        assertTrue(body.contains(""""content_type":"image/png""""), body)
    }

    @Test
    fun `every file is put and its key comes back against its own slot`() = runTest {
        val transport = sessionUploadStub()

        val keys = transport.uploader().upload("sess-1", files)

        assertEquals(
            mapOf(
                SessionUploadSlot.ID_FRONT to "key-id_front",
                SessionUploadSlot.ID_BACK to "key-id_back",
                SessionUploadSlot.SELFIE_FRONT to "key-selfie_front",
            ),
            keys,
        )
        assertEquals(3, transport.requests.count { it.url.startsWith(UPLOAD_HOST) })
    }

    @Test
    fun `the s3 puts carry a content type and nothing else of ours`() = runTest {
        val transport = sessionUploadStub()

        transport.uploader().upload("sess-1", files)

        val puts = transport.requests.filter { it.url.startsWith(UPLOAD_HOST) }
        puts.forEach { put ->
            assertEquals(HttpMethod.PUT, put.method)
            assertNull(put.headers["x-api-key"])
            assertNull(put.headers["Accept"])
            assertEquals(setOf("Content-Type"), put.headers.keys)
        }
        assertEquals(
            "image/png",
            puts.single { it.url.endsWith("selfie_front") }.headers["Content-Type"],
        )
    }

    @Test
    fun `an empty set of files is rejected before anything is sent`() = runTest {
        val transport = sessionUploadStub()

        val error = assertFailsWith<DeepIDVException> {
            transport.uploader().upload("sess-1", emptyMap())
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `a blank session id is rejected before anything is sent`() = runTest {
        val transport = sessionUploadStub()

        val error = assertFailsWith<DeepIDVException> { transport.uploader().upload(" ", files) }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `a url for a slot nobody asked for has nowhere to go`() = runTest {
        val transport = sessionUploadStub(
            presign = { slots -> HttpResponse(200, emptyMap(), signedUrls(slots + "id_back").encodeToByteArray()) },
        )

        val error = assertFailsWith<DeepIDVException> {
            transport.uploader().upload(
                "sess-1",
                mapOf(SessionUploadSlot.ID_FRONT to FileInput.Bytes(jpegBytes)),
            )
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertTrue(error.message.contains("id_back"), error.message)
    }

    @Test
    fun `a slot the server has never heard of fails the call`() = runTest {
        val transport = sessionUploadStub(
            presign = { HttpResponse(200, emptyMap(), signedUrls(listOf("id_sideways")).encodeToByteArray()) },
        )

        val error = assertFailsWith<DeepIDVException> {
            transport.uploader().upload(
                "sess-1",
                mapOf(SessionUploadSlot.ID_FRONT to FileInput.Bytes(jpegBytes)),
            )
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertTrue(error.message.contains("id_sideways"), error.message)
    }

    @Test
    fun `a requested slot with no url would silently drop an image`() = runTest {
        val transport = sessionUploadStub(
            presign = { HttpResponse(200, emptyMap(), signedUrls(listOf("id_front")).encodeToByteArray()) },
        )

        val error = assertFailsWith<DeepIDVException> { transport.uploader().upload("sess-1", files) }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertTrue(error.message.contains("id_back"), error.message)
    }

    @Test
    fun `a terminal session refuses the presign as a conflict`() = runTest {
        val transport = sessionUploadStub(
            presign = {
                HttpResponse(409, emptyMap(), """{"error":"Session is closed","current_step":null}""".encodeToByteArray())
            },
        )

        val error = assertFailsWith<DeepIDVException> { transport.uploader().upload("sess-1", files) }

        assertEquals(DeepIDVException.Kind.CONFLICT, error.kind)
        assertNull(error.conflict?.currentStep)
        assertEquals(0, transport.requests.count { it.url.startsWith(UPLOAD_HOST) })
    }

    @Test
    fun `one failed put fails the whole upload`() = runTest {
        val transport = sessionUploadStub(
            put = { request ->
                if (request.url.endsWith("id_back")) {
                    HttpResponse(403, emptyMap(), "<Error/>".encodeToByteArray())
                } else {
                    HttpResponse(200, emptyMap(), null)
                }
            },
        )

        val error = assertFailsWith<DeepIDVException> { transport.uploader().upload("sess-1", files) }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals("upload_url_expired", error.code)
    }

    @Test
    fun `a five hundred from s3 is retried before it is given up on`() = runTest {
        var failures = 0
        val transport = sessionUploadStub(
            put = { request ->
                if (request.url.endsWith("id_front") && failures++ == 0) {
                    HttpResponse(500, emptyMap(), null)
                } else {
                    HttpResponse(200, emptyMap(), null)
                }
            },
        )

        val keys = transport.uploader(testConfig(maxRetries = 1)).upload("sess-1", files)

        assertEquals("key-id_front", keys[SessionUploadSlot.ID_FRONT])
        assertEquals(4, transport.requests.count { it.url.startsWith(UPLOAD_HOST) })
    }

    @Test
    fun `an unreadable file fails before a single request is sent`() = runTest {
        val transport = sessionUploadStub()

        val error = assertFailsWith<DeepIDVException> {
            transport.uploader().upload(
                "sess-1",
                mapOf(SessionUploadSlot.ID_FRONT to FileInput.Bytes(byteArrayOf(1, 2, 3, 4))),
            )
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `a session upload larger than the presign cap is still sent`() = runTest {
        val transport = sessionUploadStub()
        val big = jpegBytes + ByteArray(16 * 1024 * 1024 - 4)

        transport.uploader().upload("sess-1", mapOf(SessionUploadSlot.ID_FRONT to FileInput.Bytes(big)))

        val puts = transport.requests.filter { it.url.startsWith(UPLOAD_HOST) }
        assertEquals(1, puts.size)
        assertEquals(16 * 1024 * 1024, puts.single().body!!.size)
    }

    // MARK: extra frames

    // iOS: extraFramesUploadUnderTheirOwnUploadTypes
    @Test
    fun `extra frames upload under their own upload types`() = runTest {
        val transport = sessionUploadStub()

        val keys = transport.uploader().uploadExtraFrames(
            "sess-1",
            mapOf(
                ExtraFrameSlot.ID_FRONT_1 to FileInput.Bytes(jpegBytes),
                ExtraFrameSlot.ID_FRONT_2 to FileInput.Bytes(jpegBytes),
            ),
        )

        assertEquals(
            mapOf(
                ExtraFrameSlot.ID_FRONT_1 to "key-id_front_extra_1",
                ExtraFrameSlot.ID_FRONT_2 to "key-id_front_extra_2",
            ),
            keys,
        )
        val body = transport.requests.single { it.url.endsWith(UPLOADS_PATH) }.body!!.decodeToString()
        assertEquals(setOf("id_front_extra_1", "id_front_extra_2"), uploadTypes(body).toSet())
        assertTrue(body.contains(""""file_name":"id_front_extra_1.jpg""""), body)
        assertTrue(body.contains(""""file_name":"id_front_extra_2.jpg""""), body)
        assertEquals(2, transport.requests.count { it.url.startsWith(UPLOAD_HOST) })
    }

    // iOS: aPresignAnswerForAnotherTypeIsAnError
    @Test
    fun `a presign answer for another type is an error`() = runTest {
        val transport = sessionUploadStub(
            presign = { HttpResponse(200, emptyMap(), signedUrls(listOf("id_back")).encodeToByteArray()) },
        )

        val error = assertFailsWith<DeepIDVException> {
            transport.uploader().upload(
                "sess-1",
                mapOf(SessionUploadSlot.ID_FRONT to FileInput.Bytes(pngBytes)),
            )
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals("Presign returned upload_type 'id_back' not in the request.", error.message)
        assertEquals(0, transport.requests.count { it.url.startsWith(UPLOAD_HOST) })
    }
}
