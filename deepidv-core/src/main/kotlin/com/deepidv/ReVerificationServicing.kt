package com.deepidv

/**
 * The re-verification calls: open a re-verification, start a liveness attempt,
 * ask for upload URLs, upload the capture, and read the decision.
 *
 * Every call except [uploadFrames] turns the server's business codes
 * (`{"error":"<code>"}`) into [DeepIDVException.code], with end-user-safe copy
 * in the message. Branch on the code, never on the message.
 *
 * Not part of the supported surface. It exists as an interface so the
 * re-verify screen, which lives in a different Gradle module, can be tested
 * against a stub.
 */
@InternalDeepIDVApi
interface ReVerificationServicing {

    /**
     * Opens a re-verification for the user with [email] against [workflowId].
     * [email] is sent as given: trim it first; the server lowercases it.
     */
    suspend fun create(workflowId: String, email: String): ReVerificationSession

    /**
     * Starts a liveness attempt and returns its challenge. Every call mints a new
     * attempt and drops any earlier attempt's upload keys.
     */
    suspend fun startLiveness(id: String): CustomLivenessSession

    /**
     * Mints presigned URLs for [frameCount] frames (the server accepts 3–8) and
     * the timeline, plus a clip URL when [clipMimeType] is given.
     *
     * Pass `"video/mp4"` or `null`: the clip is always PUT as `video/mp4`, so
     * announcing anything else silently loses the best-effort clip.
     */
    suspend fun requestUploadUrls(
        id: String,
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
     * Scores the uploaded capture and returns the decision, in one call that is
     * never retried automatically: a retry overlapping a still-running
     * evaluation would score the capture twice.
     */
    suspend fun completeLiveness(id: String): ReVerifyOutcome
}
