package com.deepidv.ui.liveness

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.os.SystemClock
import com.deepidv.DeepIDVClient
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.image.Nv21
import com.deepidv.ui.liveness.clip.LivenessClipRecorder
import com.deepidv.ui.liveness.clip.MediaCodecClipEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * Records a headless movement-liveness attempt into an `.mp4` replay clip.
 *
 * In the SDK's own UI flow the recorder taps the camera directly. Headless
 * integrators own the camera, so they feed this recorder the same frames they
 * hand to [DeepIDVClient.faceProbe], then pass the finished bytes to
 * [DeepIDVClient.checkMovementLiveness] as `clip`. The heavy lifting (frame
 * copy, H.264 encode, gap-capped real-time playback) is the SDK's; the
 * integrator's job is one `append` per frame plus [finish].
 *
 * Thread-safe: `append` may be called from any thread (for example, a CameraX
 * analyzer's executor). Timestamps come from the host clock at append time, so
 * the clip plays at real speed no matter how evenly frames arrive. Recording is
 * best-effort: a frame that cannot be read is skipped, and a device without a
 * usable encoder gives a null clip rather than an error.
 *
 * Create one per attempt with [DeepIDVClient.makeMovementReplayRecorder], and
 * always call [finish], which also frees the recorder's background thread.
 */
class MovementReplayRecorder internal constructor(
    private val recorder: LivenessClipRecorder,
    private val clockNanos: () -> Long = SystemClock::elapsedRealtimeNanos,
    private val onFinished: () -> Unit = {},
) {
    private val finished = AtomicBoolean(false)

    /**
     * Feeds one camera frame in `ImageFormat.YUV_420_888`: call this for every
     * frame you receive, alongside `faceProbe`. Other formats are ignored.
     *
     * The frame is copied before this returns, so the caller may close [image]
     * (or its CameraX `ImageProxy`) right after. [rotationDegrees] is the
     * clockwise turn that makes the image upright (CameraX's
     * `imageInfo.rotationDegrees`); the clip is turned upright on playback.
     */
    fun append(image: Image, rotationDegrees: Int = 0) {
        if (image.format != ImageFormat.YUV_420_888) return
        val frame = try {
            image.toColorFrame(rotationDegrees)
        } catch (e: Exception) {
            // An image that was already closed, or a malformed one: skip this frame.
            return
        } ?: return
        appendFrame(frame)
    }

    /**
     * Feeds one frame as a [Bitmap], already upright. An odd edge row or column
     * is cropped. The pixels are copied before this returns.
     */
    fun append(bitmap: Bitmap) {
        val frame = try {
            bitmap.toColorFrame()
        } catch (e: Exception) {
            // A recycled or hardware bitmap whose pixels cannot be read: skip this frame.
            return
        } ?: return
        appendFrame(frame)
    }

    /**
     * Finalizes the clip and returns the mp4 bytes, or null if nothing usable
     * was recorded. Pass the result as `clip` to
     * [DeepIDVClient.checkMovementLiveness]. Main-safe: the encoding runs on
     * the recorder's own background thread. Frames appended afterwards are
     * ignored, and a second call returns null.
     */
    suspend fun finish(): ByteArray? = try {
        recorder.finish()
    } finally {
        if (finished.compareAndSet(false, true)) onFinished()
    }

    /** Queues [frame], restamped with the host clock. */
    internal fun appendFrame(frame: ColorFrame) {
        recorder.append(
            ColorFrame(
                width = frame.width,
                height = frame.height,
                rotationDegrees = frame.rotationDegrees,
                nv21 = frame.nv21,
                timestampNanos = clockNanos(),
            ),
        )
    }
}

/**
 * Creates a replay recorder for the headless movement flow. Feed it the same
 * frames you pass to [faceProbe], then hand [MovementReplayRecorder.finish]'s
 * bytes to [DeepIDVClient.checkMovementLiveness] as `clip`. The SDK owns the
 * encoding; you own one `append` per frame.
 *
 * Each recorder encodes on a background thread of its own, freed by
 * [MovementReplayRecorder.finish].
 */
fun DeepIDVClient.makeMovementReplayRecorder(): MovementReplayRecorder {
    val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "deepidv-replay-recorder").apply { isDaemon = true }
    }
    val dispatcher = executor.asCoroutineDispatcher()
    return MovementReplayRecorder(
        recorder = LivenessClipRecorder(MediaCodecClipEncoder.Factory, dispatcher),
        // Shutting down lets the release the recorder already queued still run.
        onFinished = dispatcher::close,
    )
}

/** Copies a YUV_420_888 image into NV21, cropping an odd edge; null when too small. */
private fun Image.toColorFrame(rotationDegrees: Int): ColorFrame? {
    val evenWidth = width and 1.inv()
    val evenHeight = height and 1.inv()
    if (evenWidth == 0 || evenHeight == 0) return null
    val (y, u, v) = planes
    val nv21 = Nv21.fromYuv420(
        width = evenWidth,
        height = evenHeight,
        y = y.buffer,
        yRowStride = y.rowStride,
        yPixelStride = y.pixelStride,
        u = u.buffer,
        uRowStride = u.rowStride,
        uPixelStride = u.pixelStride,
        v = v.buffer,
        vRowStride = v.rowStride,
        vPixelStride = v.pixelStride,
    )
    return ColorFrame(evenWidth, evenHeight, rotationDegrees, nv21, timestampNanos = 0L)
}

/** Converts an upright bitmap to NV21 at rotation 0, cropping an odd edge; null when too small. */
private fun Bitmap.toColorFrame(): ColorFrame? {
    val evenWidth = width and 1.inv()
    val evenHeight = height and 1.inv()
    if (evenWidth == 0 || evenHeight == 0) return null
    val pixels = IntArray(evenWidth * evenHeight)
    getPixels(pixels, 0, evenWidth, 0, 0, evenWidth, evenHeight)
    return ColorFrame(evenWidth, evenHeight, 0, Nv21.fromArgb(pixels, evenWidth, evenHeight), timestampNanos = 0L)
}
