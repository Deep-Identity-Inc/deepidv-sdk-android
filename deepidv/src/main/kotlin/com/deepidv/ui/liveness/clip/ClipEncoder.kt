package com.deepidv.ui.liveness.clip

import com.deepidv.ui.capture.ColorFrame

/**
 * Turns a run of colour frames into an mp4. The seam between the recorder's
 * queueing and timing (plain Kotlin) and the platform codec.
 *
 * Calls are never concurrent. Every method may block, so callers keep them
 * off the main thread.
 */
internal interface ClipEncoder {

    /**
     * Encodes [frame] at [presentationTimeUs], which is strictly greater than the
     * previous call's. Throws when the frame cannot be encoded; the clip is then lost.
     */
    fun encode(frame: ColorFrame, presentationTimeUs: Long)

    /** Ends the stream and returns the finished mp4, or null when nothing was written. */
    fun finish(): ByteArray?

    /** Frees the codec and any temporary file. Idempotent; safe after [finish]. */
    fun release()
}

/** Creates an encoder for frames of the given sensor-orientation size and rotation. */
internal fun interface ClipEncoderFactory {

    /** Returns null when no encoder can handle this size on this device. */
    fun create(width: Int, height: Int, rotationDegrees: Int): ClipEncoder?
}
