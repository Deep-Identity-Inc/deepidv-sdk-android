package com.deepidv.ui.capture.face

import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.liveness.clip.LivenessClipRecorder
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The plain-Kotlin core of the face camera: where analysis frames go once they
 * are colour.
 *
 * Every [deliver]ed frame feeds the active recording first and then the hot
 * [frames] stream, so the clip keeps recording while nobody collects (the light
 * challenge is busy taking stills). Frames nobody is collecting are dropped,
 * and a busy collector resumes on the newest frame. [stop] completes [frames],
 * including for collections that start afterwards, and discards the recording.
 *
 * Thread-safe: [deliver] runs on the camera's analysis thread, the rest on
 * whatever thread the run loop is on.
 */
internal class FaceFrameStream(private val newRecorder: () -> LivenessClipRecorder) {

    private val frameIndex = AtomicInteger(0)
    private val live = MutableSharedFlow<CameraFrame>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    // Replayed so a stop() that lands before anyone collects still closes the
    // stream that collection starts.
    private val stopSignal = MutableSharedFlow<Unit>(replay = 1)

    // Guarded by `lock`.
    private val lock = Any()
    private var recorder: LivenessClipRecorder? = null
    private var stopped = false

    val frames: Flow<CameraFrame> = channelFlow {
        launch {
            stopSignal.first()
            close()
        }
        live.collect { trySend(it) }
    }
        // Keep only the latest: a collector busy with a still or an evaluation
        // resumes on what the camera sees now, not on a backlog.
        .buffer(Channel.CONFLATED)

    /** True once [stop] has been called. */
    val isStopped: Boolean get() = synchronized(lock) { stopped }

    /** Hands one analysis frame to the recording and the stream. Ignored after [stop]. */
    fun deliver(color: ColorFrame) {
        val active = synchronized(lock) {
            if (stopped) return
            recorder
        }
        active?.append(color)
        live.tryEmit(CameraFrame(index = frameIndex.getAndIncrement(), color = color))
    }

    /** Starts a recording unless one is running or the stream has stopped. */
    fun startRecording() {
        synchronized(lock) {
            if (stopped || recorder != null) return
            recorder = newRecorder()
        }
    }

    /** Ends the recording and returns its mp4, or null when none was running or the clip was lost. */
    suspend fun stopRecording(): ByteArray? {
        val active = synchronized(lock) { recorder.also { recorder = null } } ?: return null
        return active.finish()
    }

    /** Completes [frames] and discards any recording. Idempotent and non-blocking. */
    fun stop() {
        val discarded = synchronized(lock) {
            stopped = true
            recorder.also { recorder = null }
        }
        stopSignal.tryEmit(Unit)
        discarded?.cancel()
    }
}
