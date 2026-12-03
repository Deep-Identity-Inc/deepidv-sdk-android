@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.liveness

import com.deepidv.ChallengeScript
import com.deepidv.CustomFaceLivenessServicing
import com.deepidv.CustomLivenessSession
import com.deepidv.FaceLivenessResult
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessUploadUrls
import kotlinx.coroutines.CompletableDeferred

/** A canned [CustomFaceLivenessServicing] that records what it was asked (iOS `StubCustomService`). */
internal class StubCustomFaceLivenessService(
    private val script: ChallengeScript,
    var result: FaceLivenessResult = FaceLivenessResult(FaceLivenessResult.Status.SUCCEEDED, 90.0, true),
) : CustomFaceLivenessServicing {

    var createError: Throwable? = null
    var uploadError: Throwable? = null
    var fetchError: Throwable? = null

    /** When set, `createSession` suspends until it completes. */
    var createGate: CompletableDeferred<Unit>? = null

    /** When set, `uploadFrames` suspends until it completes. */
    var uploadGate: CompletableDeferred<Unit>? = null

    /** When set, `fetchResult` suspends until it completes. */
    var fetchGate: CompletableDeferred<Unit>? = null

    var createCount = 0
        private set
    var requestedFrameCount: Int? = null
        private set
    var requestedClipMime: String? = null
        private set
    var uploaded: Triple<List<ByteArray>, ByteArray, ByteArray?>? = null
        private set
    var fetchCount = 0
        private set

    override suspend fun createSession(sessionId: String): CustomLivenessSession {
        createCount++
        createGate?.await()
        createError?.let { throw it }
        return CustomLivenessSession("lv-$createCount", script)
    }

    override suspend fun requestUploadUrls(
        sessionId: String,
        frameCount: Int,
        clipMimeType: String?,
    ): LivenessUploadUrls {
        requestedFrameCount = frameCount
        requestedClipMime = clipMimeType
        return LivenessUploadUrls(
            frameUploadUrls = List(frameCount) { "https://s3/$it" },
            frameKeys = List(frameCount) { "k$it" },
            timelineUploadUrl = "https://s3/t",
            timelineKey = "kt",
            clipUploadUrl = clipMimeType?.let { "https://s3/c" },
            clipKey = clipMimeType?.let { "kc" },
        )
    }

    override suspend fun uploadFrames(
        frames: List<ByteArray>,
        timeline: ByteArray,
        clip: ByteArray?,
        urls: LivenessUploadUrls,
    ) {
        uploadGate?.await()
        uploadError?.let { throw it }
        uploaded = Triple(frames, timeline, clip)
    }

    override suspend fun fetchResult(sessionId: String): FaceLivenessResult {
        fetchCount++
        fetchGate?.await()
        fetchError?.let { throw it }
        return result
    }
}
