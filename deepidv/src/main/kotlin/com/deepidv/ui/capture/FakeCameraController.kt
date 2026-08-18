package com.deepidv.ui.capture

import com.deepidv.DeepIDVException
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.selfie.FaceQuality
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A camera that replays a script.
 *
 * Lives in the main source set rather than a test one so previews can drive a
 * capture screen without hardware, and so both modules' tests can share it.
 *
 * Frames are spaced by [frameInterval] rather than emitted in a burst, because
 * the hold-still gate is measured in elapsed time: under a virtual scheduler the
 * clock only moves when something waits, so a stream with no gaps would keep a
 * model at zero dwell forever.
 */
internal class FakeCameraController(
    private val scripted: List<CameraFrame>,
    private val stillIndex: Int? = null,
    private val frameInterval: Duration = 100.milliseconds,
) : CameraController {

    /** True once [start] has been called. */
    var started: Boolean = false
        private set

    /** How many times the camera was opened — a two-sided capture must open it once. */
    var startCount: Int = 0
        private set

    /** True once [stop] has been called. */
    var stopped: Boolean = false
        private set

    /** How many times a still was taken. */
    var stillCount: Int = 0
        private set

    /** Set to have [start] fail, standing in for a camera that will not open. */
    var startError: Throwable? = null

    /** Set to have [captureStill] fail, so the fallback-to-stream path is exercised. */
    var stillError: Throwable? = null

    override val frames: Flow<CameraFrame> = flow {
        for (frame in scripted) {
            delay(frameInterval)
            emit(frame)
        }
    }

    override suspend fun start() {
        startError?.let { throw it }
        started = true
        startCount++
    }

    override fun stop() {
        stopped = true
    }

    override suspend fun captureStill(): CameraFrame {
        stillError?.let { throw it }
        stillCount++
        val index = stillIndex ?: scripted.lastIndex
        return scripted.getOrNull(index)
            ?: throw DeepIDVException.captureFailed("No frame available to capture.")
    }

    companion object {
        /**
         * A controller whose frames carry pre-baked document readings.
         *
         * A factory rather than a constructor overload: a list of qualities and a
         * list of faces erase to the same JVM signature.
         */
        fun ofQualities(
            qualities: List<CaptureQuality>,
            stillIndex: Int? = null,
            frameInterval: Duration = 100.milliseconds,
        ): FakeCameraController = FakeCameraController(
            scripted = qualities.mapIndexed { index, quality ->
                CameraFrame(index = index, syntheticQuality = quality)
            },
            stillIndex = stillIndex,
            frameInterval = frameInterval,
        )

        /** A controller whose frames carry pre-baked face readings. */
        fun ofFaces(
            faces: List<FaceQuality>,
            stillIndex: Int? = null,
            frameInterval: Duration = 100.milliseconds,
        ): FakeCameraController = FakeCameraController(
            scripted = faces.mapIndexed { index, face ->
                CameraFrame(index = index, syntheticFace = face)
            },
            stillIndex = stillIndex,
            frameInterval = frameInterval,
        )

        /** A controller that emits [frameCount] frames carrying nothing at all. */
        fun ofFrames(
            frameCount: Int,
            stillIndex: Int? = null,
            frameInterval: Duration = 100.milliseconds,
        ): FakeCameraController = FakeCameraController(
            scripted = List(frameCount) { CameraFrame(index = it) },
            stillIndex = stillIndex,
            frameInterval = frameInterval,
        )
    }
}
