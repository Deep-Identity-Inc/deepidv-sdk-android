package com.deepidv

/**
 * The four calls a workflow's custom liveness step makes: start an attempt,
 * ask for upload URLs, upload the capture, and read the verdict.
 *
 * Not part of the supported surface. It exists as an interface so the capture
 * screen, which lives in a different Gradle module, can be tested against a
 * stub.
 */
@InternalDeepIDVApi
interface CustomFaceLivenessServicing {

    /** Starts an attempt and returns the challenge to run. A fresh start replaces any earlier one. */
    suspend fun createSession(sessionId: String): CustomLivenessSession

    /**
     * Mints presigned URLs for [frameCount] frames and the timeline, plus a
     * clip URL when [clipMimeType] is given and the server accepts it.
     */
    suspend fun requestUploadUrls(
        sessionId: String,
        frameCount: Int,
        clipMimeType: String? = null,
    ): LivenessUploadUrls

    /**
     * PUTs the frames and the timeline, and returns once both have landed. The
     * clip, when there is one, is sent afterwards on a best-effort basis and
     * never fails or delays this call.
     */
    suspend fun uploadFrames(
        frames: List<ByteArray>,
        timeline: ByteArray,
        clip: ByteArray?,
        urls: LivenessUploadUrls,
    )

    /**
     * Scores the uploaded attempt, in one call. A face that is not live is a
     * result with `passed == false`, not an error.
     */
    suspend fun fetchResult(sessionId: String): FaceLivenessResult
}
