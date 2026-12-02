package com.deepidv.internal.services.liveness

import com.deepidv.ChallengeScript
import com.deepidv.ChallengeType
import com.deepidv.CustomFaceLivenessServicing
import com.deepidv.CustomLivenessSession
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.FileInput
import com.deepidv.LivenessUploadUrls
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Records every call so tests can assert the orchestration's sequence and arguments. */
private class RecordingLivenessService(
    private val script: ChallengeScript = ChallengeScript(ChallengeType.FACE_MOVEMENT, durationMs = 2000, steps = emptyList()),
    private val result: FaceLivenessResult = FaceLivenessResult(FaceLivenessResult.Status.SUCCEEDED, 95.0, passed = true),
) : CustomFaceLivenessServicing {
    var createdSessionId: String? = null
    var uploadUrlSessionId: String? = null
    var uploadUrlFrameCount: Int? = null
    var uploadUrlClipMime: String? = null
    var uploadedFrames: List<ByteArray>? = null
    var uploadedTimeline: ByteArray? = null
    var uploadedClip: ByteArray? = null
    var fetchSessionId: String? = null

    override suspend fun createSession(sessionId: String): CustomLivenessSession {
        createdSessionId = sessionId
        return CustomLivenessSession(livenessSessionId = "lv-1", script = script)
    }

    override suspend fun requestUploadUrls(sessionId: String, frameCount: Int, clipMimeType: String?): LivenessUploadUrls {
        uploadUrlSessionId = sessionId
        uploadUrlFrameCount = frameCount
        uploadUrlClipMime = clipMimeType
        return LivenessUploadUrls(
            frameUploadUrls = (0 until frameCount).map { "https://s3/f$it" },
            frameKeys = (0 until frameCount).map { "k$it" },
            timelineUploadUrl = "https://s3/t",
            timelineKey = "kt",
        )
    }

    override suspend fun uploadFrames(frames: List<ByteArray>, timeline: ByteArray, clip: ByteArray?, urls: LivenessUploadUrls) {
        uploadedFrames = frames
        uploadedTimeline = timeline
        uploadedClip = clip
    }

    override suspend fun fetchResult(sessionId: String): FaceLivenessResult {
        fetchSessionId = sessionId
        return result
    }
}

private fun frame(i: Int): FileInput = FileInput.Bytes(byteArrayOf(i.toByte()))

private fun frames(count: Int, from: Int = 0): List<FileInput> = (from until from + count).map(::frame)

class HeadlessMovementLivenessTest {

    // iOS: sequencesCreateUploadResultForMovement
    @Test
    fun `sequences create, upload and result for movement`() = runTest {
        val svc = RecordingLivenessService()

        val result = runMovementLiveness(sessionId = "sess-1", frames = frames(3, from = 1), service = svc)

        assertEquals("sess-1", svc.createdSessionId)
        assertEquals("sess-1", svc.uploadUrlSessionId)
        assertEquals(3, svc.uploadUrlFrameCount)
        assertNull(svc.uploadUrlClipMime)
        assertEquals(3, svc.uploadedFrames?.size)
        assertNull(svc.uploadedClip)
        assertEquals("sess-1", svc.fetchSessionId)
        assertTrue(result.passed)
    }

    // iOS: throwsValidationBelowThreeFrames
    @Test
    fun `fewer than three frames fail validation before any request`() = runTest {
        val svc = RecordingLivenessService()

        val error = assertFailsWith<DeepIDVException> {
            runMovementLiveness(sessionId = "sess-1", frames = frames(2, from = 1), service = svc)
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals("Face movement liveness needs at least 3 frames, got 2.", error.message)
        assertNull(svc.createdSessionId)
    }

    // iOS: throwsWhenStepReturnsNonMovementScript
    @Test
    fun `a non-movement script fails validation before upload`() = runTest {
        val svc = RecordingLivenessService(
            script = ChallengeScript(ChallengeType.FACE_MOVEMENT_AND_LIGHT, durationMs = 2000, steps = emptyList()),
        )

        val error = assertFailsWith<DeepIDVException> {
            runMovementLiveness(sessionId = "sess-1", frames = frames(3, from = 1), service = svc)
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(
            "Headless movement liveness needs a movement-configured face-liveness step, " +
                "but the workflow returned FaceMovementAndLightChallenge. " +
                "Use CustomFaceLivenessScreen for the light challenge.",
            error.message,
        )
        assertNull(svc.uploadUrlSessionId)
    }

    // iOS: samplesDownToEightFrames
    @Test
    fun `twenty frames are sampled down to eight`() = runTest {
        val svc = RecordingLivenessService()

        runMovementLiveness(sessionId = "sess-1", frames = frames(20), service = svc)

        assertEquals(8, svc.uploadUrlFrameCount)
        assertEquals(8, svc.uploadedFrames?.size)
    }

    // iOS: samplesNineFramesKeepingFirstAndLast
    @Test
    fun `nine frames are sampled to eight keeping the first and last`() = runTest {
        val svc = RecordingLivenessService()

        runMovementLiveness(sessionId = "sess-1", frames = frames(9), service = svc)

        val uploaded = svc.uploadedFrames!!
        assertEquals(8, uploaded.size)
        assertContentEquals(byteArrayOf(0), uploaded.first())
        assertContentEquals(byteArrayOf(8), uploaded.last())
    }

    // iOS: uploadsReplayClipWhenProvided
    @Test
    fun `a replay clip is uploaded as mp4 when provided`() = runTest {
        val svc = RecordingLivenessService()
        val clip = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte())

        runMovementLiveness(sessionId = "sess-1", frames = frames(3, from = 1), clip = clip, service = svc)

        assertEquals("video/mp4", svc.uploadUrlClipMime)
        assertContentEquals(clip, svc.uploadedClip)
    }

    // iOS: noClipMimeWhenClipAbsent
    @Test
    fun `no clip mime is requested when the clip is absent`() = runTest {
        val svc = RecordingLivenessService()

        runMovementLiveness(sessionId = "sess-1", frames = frames(3, from = 1), service = svc)

        assertNull(svc.uploadUrlClipMime)
        assertNull(svc.uploadedClip)
    }

    @Test
    fun `the timeline is an empty json array`() = runTest {
        val svc = RecordingLivenessService()

        runMovementLiveness(sessionId = "sess-1", frames = frames(3, from = 1), service = svc)

        assertEquals("[]", svc.uploadedTimeline?.decodeToString())
    }
}
