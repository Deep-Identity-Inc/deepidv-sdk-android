package com.deepidv.internal.services.liveness

import com.deepidv.CustomFaceLivenessServicing
import com.deepidv.CustomLivenessSession
import com.deepidv.FaceLivenessResult
import com.deepidv.LivenessUploadUrls
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.Auth
import com.deepidv.internal.models.liveness.CustomLivenessStartWire
import com.deepidv.internal.models.liveness.LivenessActionBody
import com.deepidv.internal.models.liveness.LivenessEnvelopeWire
import com.deepidv.internal.models.liveness.LivenessResultWire
import com.deepidv.internal.models.liveness.LivenessUploadUrlBody
import com.deepidv.internal.models.liveness.LivenessUploadUrlsWire
import com.deepidv.internal.models.liveness.toResult
import com.deepidv.internal.models.liveness.toSession
import com.deepidv.internal.models.liveness.toUrls
import com.deepidv.internal.services.workflow.requireSessionId
import com.deepidv.internal.upload.LivenessFrameUploader

/**
 * Drives a workflow's `FACE_LIVENESS` step (`start → upload-url → complete`)
 * against an existing session.
 *
 * The challenge type and the pass threshold live in the step's server-side
 * config, so the client sends neither. `complete` is synchronous on the server
 * and returns its own `passed`, so it is one call, never a poll, and the verdict
 * is never recomputed here.
 */
internal class CustomFaceLivenessService(
    private val api: ApiClient,
    private val uploader: LivenessFrameUploader,
) : CustomFaceLivenessServicing {

    override suspend fun createSession(sessionId: String): CustomLivenessSession {
        requireSessionId(sessionId)
        return api.post<LivenessActionBody, LivenessEnvelopeWire<CustomLivenessStartWire>>(
            path = stepPath(sessionId),
            body = LivenessActionBody(action = "start"),
        ).liveness.toSession()
    }

    override suspend fun requestUploadUrls(
        sessionId: String,
        frameCount: Int,
        clipMimeType: String?,
    ): LivenessUploadUrls {
        requireSessionId(sessionId)
        return api.post<LivenessUploadUrlBody, LivenessEnvelopeWire<LivenessUploadUrlsWire>>(
            path = stepPath(sessionId),
            body = LivenessUploadUrlBody(
                action = "upload-url",
                frameCount = frameCount,
                clipMimeType = clipMimeType,
            ),
        ).liveness.toUrls()
    }

    override suspend fun uploadFrames(
        frames: List<ByteArray>,
        timeline: ByteArray,
        clip: ByteArray?,
        urls: LivenessUploadUrls,
    ) {
        uploader.upload(frames, timeline, clip, urls)
    }

    override suspend fun fetchResult(sessionId: String): FaceLivenessResult {
        requireSessionId(sessionId)
        return api.post<LivenessActionBody, LivenessEnvelopeWire<LivenessResultWire>>(
            path = stepPath(sessionId),
            body = LivenessActionBody(action = "complete"),
        ).liveness.toResult()
    }

    /** iOS's spelling of the step path; the server accepts either. */
    private fun stepPath(sessionId: String): String =
        "/v1/sessions/${Auth.encodePathSegment(sessionId)}/steps/face-liveness"
}
