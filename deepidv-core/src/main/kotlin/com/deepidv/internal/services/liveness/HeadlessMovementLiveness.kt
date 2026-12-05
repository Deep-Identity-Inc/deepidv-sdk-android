package com.deepidv.internal.services.liveness

import com.deepidv.ChallengeType
import com.deepidv.CustomFaceLivenessServicing
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.FileInput
import com.deepidv.normalize
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Minimum frames the server needs to score a movement attempt. */
internal const val MIN_MOVEMENT_FRAMES = 3

/** Server per-request upload cap: `upload-url` bounds `frame_count` to 1–8. */
internal const val MAX_MOVEMENT_FRAMES = 8

/**
 * Headless custom face-MOVEMENT liveness: uploads a caller-supplied, ordered
 * "move closer" sequence and returns the server's verdict. Pure orchestration
 * over [CustomFaceLivenessServicing] — no camera, no UI.
 *
 * Movement only: the light challenge needs SDK-driven full-screen flashes and
 * cannot run headless. If the session's `face-liveness` step is configured for
 * the light challenge, this fails with `VALIDATION` before any frame uploads.
 *
 * Main-safe: the frames are read on [ioDispatcher].
 */
internal suspend fun runMovementLiveness(
    sessionId: String,
    frames: List<FileInput>,
    clip: ByteArray? = null,
    service: CustomFaceLivenessServicing,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): FaceLivenessResult {
    if (frames.size < MIN_MOVEMENT_FRAMES) {
        throw DeepIDVException.validation(
            "Face movement liveness needs at least $MIN_MOVEMENT_FRAMES frames, got ${frames.size}.",
        )
    }
    // Resolved to bytes before any network I/O, so bad input fails as VALIDATION. A File or
    // ContentUri frame is blocking disk/IPC I/O, so the read runs on [ioDispatcher], never the
    // caller's (usually main) dispatcher.
    val data = withContext(ioDispatcher) {
        frames.sampledEvenly(MAX_MOVEMENT_FRAMES).map { it.normalize() }
    }

    val session = service.createSession(sessionId)
    if (session.script.challengeType != ChallengeType.FACE_MOVEMENT) {
        throw DeepIDVException.validation(
            "Headless movement liveness needs a movement-configured face-liveness step, " +
                "but the workflow returned ${session.script.challengeType.wireValue}. " +
                "Use CustomFaceLivenessScreen for the light challenge.",
        )
    }
    // The clip PUT is always video/mp4, so the mime is fixed when a clip is present.
    val urls = service.requestUploadUrls(
        sessionId = sessionId,
        frameCount = data.size,
        clipMimeType = if (clip != null) "video/mp4" else null,
    )
    // A minimal placeholder timeline: server movement scoring reads only the frames.
    service.uploadFrames(data, "[]".encodeToByteArray(), clip, urls)
    return service.fetchResult(sessionId)
}

/** Evenly picks [count] items across the list, keeping order; unchanged when it already fits. */
private fun <T> List<T>.sampledEvenly(count: Int): List<T> {
    if (size <= count) return this
    return (0 until count).map { this[it * (size - 1) / (count - 1)] }
}
