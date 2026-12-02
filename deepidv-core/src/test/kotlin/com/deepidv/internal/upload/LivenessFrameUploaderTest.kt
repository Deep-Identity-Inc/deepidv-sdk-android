@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.deepidv.internal.upload

import com.deepidv.DeepIDVException
import com.deepidv.LivenessUploadUrls
import com.deepidv.internal.http.HttpMethod
import com.deepidv.internal.http.HttpRequest
import com.deepidv.internal.http.HttpResponse
import com.deepidv.internal.http.HttpTransportStub
import com.deepidv.internal.services.testConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val S3 = "https://s3.test"
private const val CLIP_URL = "$S3/clip"

private fun urls(frames: Int, clip: Boolean = false) = LivenessUploadUrls(
    frameUploadUrls = (0 until frames).map { "$S3/frame_$it" },
    frameKeys = (0 until frames).map { "k/frame_$it.jpg" },
    timelineUploadUrl = "$S3/timeline",
    timelineKey = "k/timeline.json",
    clipUploadUrl = if (clip) CLIP_URL else null,
    clipKey = if (clip) "k/clip.mp4" else null,
)

private fun frames(count: Int): List<ByteArray> = List(count) { byteArrayOf(it.toByte()) }

private val timeline = "[]".encodeToByteArray()
private val clip = byteArrayOf(9, 9, 9)

/** An S3 routed by URL: the PUTs run in parallel, so a positional script would be racy. */
private fun s3Stub(answer: (HttpRequest) -> HttpResponse = { HttpResponse(200, emptyMap(), null) }) =
    HttpTransportStub().apply { fallback = answer }

private fun HttpTransportStub.uploader(clipScope: CoroutineScope, maxRetries: Int = 0) =
    LivenessFrameUploader(
        putClient = PresignedPutClient(testConfig(maxRetries), this, sleeper = {}, jitter = { 1.0 }),
        clipScope = clipScope,
    )

/**
 * The clip runs on the test's `backgroundScope`, which fails the test on any
 * exception that escapes it. Its work is run with `runCurrent()`, because
 * `advanceUntilIdle()` does not wait for background coroutines.
 */
private fun TestScope.uploaderOn(stub: HttpTransportStub, maxRetries: Int = 0) =
    stub.uploader(backgroundScope, maxRetries)

private fun HttpTransportStub.putsTo(prefix: String) = requests.filter { it.url.startsWith(prefix) }

class LivenessFrameUploaderTest {

    @Test
    fun `frames and the timeline are put with their signed content types`() = runTest {
        val stub = s3Stub()

        uploaderOn(stub).upload(frames(3), timeline, clip = null, urls = urls(3))

        val framePuts = stub.putsTo("$S3/frame_")
        assertEquals(setOf("$S3/frame_0", "$S3/frame_1", "$S3/frame_2"), framePuts.map { it.url }.toSet())
        framePuts.forEach {
            assertEquals(HttpMethod.PUT, it.method)
            assertEquals("image/jpeg", it.headers["Content-Type"])
        }
        // Frame i goes to url i.
        framePuts.forEach { put ->
            val index = put.url.substringAfterLast('_').toInt()
            assertEquals(index.toByte(), put.body!!.single())
        }
        val timelinePut = stub.putsTo("$S3/timeline").single()
        assertEquals(HttpMethod.PUT, timelinePut.method)
        assertEquals("application/json", timelinePut.headers["Content-Type"])
        assertEquals(4, stub.callCount)
    }

    @Test
    fun `frames beyond the signed urls are dropped`() = runTest {
        val stub = s3Stub()

        uploaderOn(stub).upload(frames(4), timeline, clip = null, urls = urls(3))

        assertEquals(3, stub.putsTo("$S3/frame_").size)
        assertEquals(1, stub.putsTo("$S3/timeline").size)
    }

    @Test
    fun `a failed frame put fails the upload`() = runTest {
        val stub = s3Stub { request ->
            if (request.url == "$S3/frame_1") HttpResponse(403, emptyMap(), null)
            else HttpResponse(200, emptyMap(), null)
        }

        val error = assertFailsWith<DeepIDVException> {
            uploaderOn(stub).upload(frames(3), timeline, clip = clip, urls = urls(3, clip = true))
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertEquals("upload_url_expired", error.code)
        runCurrent()
        // A failed required upload never goes on to the clip.
        assertEquals(0, stub.putsTo(CLIP_URL).size)
    }

    @Test
    fun `the clip is put after the required uploads, as video mp4`() = runTest {
        val stub = s3Stub()

        uploaderOn(stub).upload(frames(3), timeline, clip = clip, urls = urls(3, clip = true))
        runCurrent()

        val clipPut = stub.putsTo(CLIP_URL).single()
        assertEquals(HttpMethod.PUT, clipPut.method)
        assertEquals("video/mp4", clipPut.headers["Content-Type"])
        assertTrue(clipPut.body!!.contentEquals(clip))
        assertEquals(clipPut, stub.requests.last())
        assertEquals(5, stub.callCount)
    }

    @Test
    fun `no clip url means no clip put`() = runTest {
        val stub = s3Stub()

        uploaderOn(stub).upload(frames(3), timeline, clip = clip, urls = urls(3, clip = false))
        runCurrent()

        assertEquals(4, stub.callCount)
        assertTrue(stub.requests.none { it.headers["Content-Type"] == "video/mp4" })
    }

    @Test
    fun `a failing clip never fails the attempt`() = runTest {
        val stub = s3Stub { request ->
            if (request.url == CLIP_URL) HttpResponse(500, emptyMap(), null)
            else HttpResponse(200, emptyMap(), null)
        }

        // Returns normally even though the clip will never land.
        uploaderOn(stub, maxRetries = 2).upload(frames(3), timeline, clip = clip, urls = urls(3, clip = true))
        runCurrent()

        // The clip was tried (and retried), and its failure was swallowed rather
        // than reported to the test scope.
        assertEquals(3, stub.putsTo(CLIP_URL).size)
    }

    @Test
    fun `the clip outlives the caller's scope`() = runTest {
        val stub = s3Stub()
        val clipScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val uploader = stub.uploader(clipScope)

        val caller = launch {
            uploader.upload(frames(3), timeline, clip = clip, urls = urls(3, clip = true))
            // The screen that ran the attempt goes away the moment the result is in.
            cancel()
        }
        advanceUntilIdle()

        assertTrue(caller.isCancelled)
        assertEquals(1, stub.putsTo(CLIP_URL).size)
        clipScope.cancel()
    }
}
