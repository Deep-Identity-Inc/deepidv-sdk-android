package com.deepidv.ui.liveness.clip

import com.deepidv.ui.capture.ColorFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Records the liveness camera feed into the operator replay clip, best-effort.
 *
 * Ported from iOS `LivenessClipRecorder`. [append] only queues: it is called from
 * the camera's analysis thread and must never hold that thread up, so a backlog
 * beyond [queueCapacity] drops its oldest frame. A single drain on [dispatcher]
 * feeds the queue to the encoder, stamping frames with [ClipClock].
 *
 * Losing the clip never fails a liveness run: a missing encoder, a factory or
 * encoder that throws, or no frames at all each end in a null clip.
 *
 * [ColorFrame.nv21] is only read, never mutated.
 */
internal class LivenessClipRecorder(
    private val factory: ClipEncoderFactory,
    private val dispatcher: CoroutineDispatcher,
    private val queueCapacity: Int = 12,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    // Guarded by `lock`.
    private val lock = Any()
    private val queue = ArrayDeque<ColorFrame>()
    private var closed = false
    private var cancelled = false
    private var drainScheduled = false

    // Guarded by `encoding`: only one drain, finish or cancel touches the encoder at a time.
    private val encoding = Mutex()
    private var encoder: ClipEncoder? = null
    private var disabled = false
    private var encodedCount = 0
    private val clock = ClipClock()

    /** Queues [frame] for the clip. Thread-safe and never blocks; ignored once finished or cancelled. */
    fun append(frame: ColorFrame) {
        val launchDrain = synchronized(lock) {
            if (closed) return
            queue.addLast(frame)
            while (queue.size > queueCapacity) queue.removeFirst()
            !drainScheduled.also { drainScheduled = true }
        }
        if (launchDrain) scope.launch { backgroundDrain() }
    }

    /**
     * Encodes whatever is still queued and returns the finished mp4, or null
     * when no frame was encoded or anything failed. The encoder is always
     * released. Runs on the recorder's dispatcher, so it is main-safe.
     */
    suspend fun finish(): ByteArray? {
        synchronized(lock) {
            if (closed) return null
            closed = true
        }
        return try {
            withContext(dispatcher) {
                encoding.withLock {
                    try {
                        while (true) encodeOne(nextQueued() ?: break)
                        val active = encoder
                        if (active == null || disabled || encodedCount == 0 || isCancelled()) null
                        else active.finish()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    } finally {
                        releaseEncoder()
                    }
                }
            }
        } catch (e: CancellationException) {
            cancel()
            throw e
        }
    }

    /** Discards the clip and releases the encoder. Never blocks; idempotent. */
    fun cancel() {
        synchronized(lock) {
            closed = true
            cancelled = true
            queue.clear()
        }
        // Whoever holds the encoder releases it on the way out when it is busy.
        if (encoding.tryLock()) {
            try {
                releaseEncoder()
            } finally {
                encoding.unlock()
            }
        }
    }

    private suspend fun backgroundDrain() {
        encoding.withLock {
            while (true) {
                val frame = synchronized(lock) {
                    val next = if (cancelled) null else queue.removeFirstOrNull()
                    if (next == null) drainScheduled = false
                    next
                } ?: break
                encodeOne(frame)
            }
            if (isCancelled()) releaseEncoder()
        }
    }

    private fun nextQueued(): ColorFrame? = synchronized(lock) {
        if (cancelled) null else queue.removeFirstOrNull()
    }

    private fun isCancelled(): Boolean = synchronized(lock) { cancelled }

    /** Encodes one frame, creating the encoder from the first. Any failure disables the clip. */
    private fun encodeOne(frame: ColorFrame) {
        if (disabled) return
        val active = encoder ?: try {
            factory.create(frame.width, frame.height, frame.rotationDegrees)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }.also { encoder = it }
        if (active == null) {
            disabled = true
            return
        }
        try {
            active.encode(frame, clock.next(frame.timestampNanos))
            encodedCount++
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            disabled = true
            releaseEncoder()
        }
    }

    private fun releaseEncoder() {
        val active = encoder ?: return
        encoder = null
        disabled = true
        try {
            active.release()
        } catch (_: Exception) {
            // Best-effort: a codec that fails to release has nothing left to give.
        }
    }
}
