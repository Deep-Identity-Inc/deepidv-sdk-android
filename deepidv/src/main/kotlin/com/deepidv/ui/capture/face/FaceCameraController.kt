package com.deepidv.ui.capture.face

import com.deepidv.ui.capture.CameraController

/**
 * The front camera as the face flows need it: the [CameraController] stream and
 * stills, plus the two extras liveness uses.
 *
 * [frames] is hot on a real device: analysis keeps running whether or not anyone
 * collects, so a clip started with [startRecording] keeps recording while the
 * light challenge is busy taking stills. [stop] also discards any recording.
 */
internal interface FaceCameraController : CameraController {

    /**
     * Holds or releases auto-exposure and auto-white-balance, so the screen's
     * colour flashes are not corrected away. Best-effort: a no-op where the
     * device cannot lock. Implementations must not throw.
     */
    fun setExposureAndWhiteBalanceLocked(locked: Boolean)

    /** Starts recording analysis frames into the replay clip. Idempotent. */
    fun startRecording()

    /** Ends the recording and returns the mp4, or null when there is no clip. */
    suspend fun stopRecording(): ByteArray?
}

/**
 * Picks the auto-exposure frame-rate range that best holds [target] fps.
 *
 * In order: exactly [target]; else the highest fixed range between 24 and
 * [target]; else the range containing [target] with the highest floor, so low
 * light drags the rate down as little as possible; else null, leaving the
 * camera's default.
 */
internal fun chooseAeFpsRange(available: List<IntRange>, target: Int = 30): IntRange? =
    available.firstOrNull { it.first == target && it.last == target }
        ?: available.filter { it.first == it.last && it.first in 24..target }.maxByOrNull { it.first }
        ?: available.filter { target in it }.maxByOrNull { it.first }
