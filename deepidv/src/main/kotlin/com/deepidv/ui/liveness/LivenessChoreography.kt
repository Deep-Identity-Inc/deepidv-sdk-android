package com.deepidv.ui.liveness

import com.deepidv.ChallengeScript
import com.deepidv.ChallengeType
import com.deepidv.ui.capture.selfie.FaceQuality

/**
 * The liveness challenge's per-frame state machine, ported line for line from
 * iOS `LivenessChoreography` (`CustomLivenessCaptureController.swift`).
 *
 * It first waits for one adequate, centred face held for [HOLD_CENTERED_FRAMES]
 * frames in a row. It then tracks how far the face has approached, from its
 * width on the first frame after centering toward [TARGET_FACE_WIDTH_RATIO],
 * and reports each of [MOVEMENT_CHECKPOINTS] once, in ascending order, as that
 * progress reaches it. The light challenge is time-driven, so its caller
 * ignores the movement progress. Not thread-safe: feed it from one thread.
 */
internal class LivenessChoreography(private val script: ChallengeScript) {

    /** What one frame changed. */
    data class Tick(
        val centeringDone: Boolean,
        val progress: Double,
        val checkpointsToCapture: List<Double>,
        /** Centering is waiting for the face to move back (movement challenge only). */
        val tooClose: Boolean = false,
    )

    private var centeredFrames = 0
    private var startRatio: Double? = null
    private val firedCheckpoints = mutableSetOf<Int>()

    /** True once a face has been held centred for [HOLD_CENTERED_FRAMES] frames. */
    var centeringDone: Boolean = false
        private set

    /** True once every movement checkpoint has fired. */
    val movementComplete: Boolean
        get() = firedCheckpoints.size == MOVEMENT_CHECKPOINTS.size

    /** Advances the state machine by one frame's reading. */
    fun ingest(q: FaceQuality): Tick {
        if (!centeringDone) {
            // Only the movement challenge needs room to approach; the light
            // challenge is time-driven and can start at any distance.
            val tooClose = script.challengeType == ChallengeType.FACE_MOVEMENT &&
                q.faceCount == 1 &&
                q.faceWidthRatio > MAX_START_FACE_WIDTH_RATIO
            val ok = q.faceCount == 1 &&
                q.faceWidthRatio >= MIN_FACE_WIDTH_RATIO &&
                !tooClose &&
                q.centerOffset <= MAX_CENTER_OFFSET
            centeredFrames = if (ok) centeredFrames + 1 else 0
            if (centeredFrames >= HOLD_CENTERED_FRAMES) centeringDone = true
            return Tick(centeringDone, progress = 0.0, checkpointsToCapture = emptyList(), tooClose = tooClose)
        }
        val start = startRatio ?: q.faceWidthRatio.also { startRatio = it }
        val denom = TARGET_FACE_WIDTH_RATIO - start
        val clamped = if (denom > 0) ((q.faceWidthRatio - start) / denom).coerceIn(0.0, 1.0) else 1.0
        val toCapture = mutableListOf<Double>()
        MOVEMENT_CHECKPOINTS.forEachIndexed { i, cp ->
            if (clamped >= cp && i !in firedCheckpoints) {
                firedCheckpoints += i
                toCapture += cp
            }
        }
        return Tick(centeringDone = true, progress = clamped, checkpointsToCapture = toCapture)
    }

    companion object {
        const val MIN_FACE_WIDTH_RATIO = 0.25
        const val MAX_CENTER_OFFSET = 0.20

        /** About one second at 20 fps. */
        const val HOLD_CENTERED_FRAMES = 20
        const val TARGET_FACE_WIDTH_RATIO = 0.55
        val MOVEMENT_CHECKPOINTS: List<Double> = listOf(0.0, 0.33, 0.66, 1.0)

        /**
         * The widest face the movement challenge may start from. The server
         * passes the attempt only when the face box in the last two frames is at
         * least 1.15x the first two, and the checkpoints span start to target, so
         * a start at 0.40 gives about 1.23x. A start near or past the target fires
         * every checkpoint at once (about 1.0x) and always fails, which is exactly
         * where a retry begins, since the previous attempt ended at the target.
         */
        const val MAX_START_FACE_WIDTH_RATIO = 0.40
    }
}
