package com.deepidv.ui.capture.face

import com.deepidv.DeepIDVException
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.selfie.FaceQuality
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A front camera that replays a script, for the liveness run loop's tests and previews.
 *
 * [frames] reads from one shared cursor, so a second collection resumes where the
 * first stopped: the live loop collects once to centre the face and again to
 * follow the movement, as it does against the real hot stream. Frames are spaced
 * by [frameInterval] so virtual time moves. The stream ends with the script or
 * when [stop] is called.
 *
 * Not thread-safe; it is driven from one test coroutine.
 */
internal class FakeFaceCameraController(
    private val scripted: List<CameraFrame>,
    private val frameInterval: Duration = 50.milliseconds,
    /** What [stopRecording] hands back for a recording that was started. */
    var clip: ByteArray? = byteArrayOf(9),
) : FaceCameraController {

    private var cursor = 0
    private var recording = false

    /** How many times the camera was opened. */
    var startCount: Int = 0
        private set

    /** True once [stop] has been called. */
    var stopped: Boolean = false
        private set

    /** How many stills were asked for, including the ones that failed. */
    var stillCount: Int = 0
        private set

    /** How many times [startRecording] was called. */
    var startRecordingCount: Int = 0
        private set

    /** How many frames had been emitted when the recording first started, or null if it never did. */
    var framesEmittedAtRecordingStart: Int? = null
        private set

    /** How many times [stopRecording] was called. */
    var stopRecordingCount: Int = 0
        private set

    /** Every [setExposureAndWhiteBalanceLocked] call, in order. */
    val lockHistory: List<Boolean> get() = locks.toList()
    private val locks = mutableListOf<Boolean>()

    /** Set to have [start] fail, standing in for a camera that will not open. */
    var startError: Throwable? = null

    /** The 1-based still calls that fail with `captureFailed`. */
    var stillErrorOnCalls: Set<Int> = emptySet()

    /**
     * Set to have [setExposureAndWhiteBalanceLocked] throw. This breaks the
     * interface's no-throw contract on purpose, so the caller's guard is tested.
     */
    var lockError: Throwable? = null

    override val frames: Flow<CameraFrame> = flow {
        while (!stopped && cursor < scripted.size) {
            delay(frameInterval)
            if (stopped) break
            // Advanced before emitting: a collector that stops after this frame
            // (take(n)) has still consumed it.
            val frame = scripted[cursor++]
            emit(frame)
        }
    }

    override suspend fun start() {
        startError?.let { throw it }
        startCount++
    }

    override fun stop() {
        stopped = true
        recording = false
    }

    override suspend fun captureStill(): CameraFrame {
        // As on the real camera, a stopped camera takes no stills.
        if (stopped) throw DeepIDVException.captureFailed("Photo capture failed.")
        stillCount++
        if (stillCount in stillErrorOnCalls) {
            throw DeepIDVException.captureFailed("Photo capture failed.")
        }
        return CameraFrame(index = 1000 + stillCount, jpeg = byteArrayOf(stillCount.toByte()))
    }

    override fun setExposureAndWhiteBalanceLocked(locked: Boolean) {
        locks += locked
        lockError?.let { throw it }
    }

    override fun startRecording() {
        startRecordingCount++
        if (recording || stopped) return
        recording = true
        if (framesEmittedAtRecordingStart == null) framesEmittedAtRecordingStart = cursor
    }

    override suspend fun stopRecording(): ByteArray? {
        stopRecordingCount++
        if (!recording) return null
        recording = false
        return clip
    }

    companion object {
        /** A camera whose frames carry pre-baked face readings, indexed from zero. */
        fun ofFaces(
            faces: List<FaceQuality>,
            frameInterval: Duration = 50.milliseconds,
        ): FakeFaceCameraController = FakeFaceCameraController(
            scripted = faces.mapIndexed { index, face -> CameraFrame(index = index, syntheticFace = face) },
            frameInterval = frameInterval,
        )
    }
}
