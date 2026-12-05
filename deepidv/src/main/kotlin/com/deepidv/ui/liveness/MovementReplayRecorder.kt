package com.deepidv.ui.liveness

import android.graphics.Bitmap
import android.media.Image
import android.os.SystemClock
import com.deepidv.DeepIDVClient
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.image.toColorFrame
import com.deepidv.ui.capture.retiringSingleThread
import com.deepidv.ui.liveness.clip.LivenessClipRecorder
import com.deepidv.ui.liveness.clip.MediaCodecClipEncoder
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
 * Thread-safe: `append` may be called from any background thread (for
 * example, a CameraX analyzer's executor), but not the main thread, because
 * each frame is copied on the calling thread. Timestamps come from the host clock at append time, so
 * the clip plays at real speed no matter how evenly frames arrive. Recording is
 * best-effort: a frame that cannot be read is skipped, and a device without a
 * usable encoder gives a null clip rather than an error.
 *
 * Create one per attempt with [DeepIDVClient.makeMovementReplayRecorder].
 * **Always call [finish], in a `finally`, even when the attempt is abandoned**
 * (cancelled, failed, or its result no longer wanted): until then the recorder
 * holds a started hardware video encoder and a temporary video of the
 * applicant's face in the app's cache, and both are released only when the
 * object is garbage-collected — or, for the file, never, if the process dies
 * first.
 *
 * ```
 * val recorder = client.makeMovementReplayRecorder()
 * try {
 *     // recorder.append(image, rotationDegrees) for each analysis frame
 *     val clip = recorder.finish()
 *     // client.checkMovementLiveness(…, clip = clip)
 * } finally {
 *     // Returns null once finished; on an abandoned attempt it releases
 *     // the encoder and deletes the temporary file.
 *     recorder.finish()
 * }
 * ```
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
     * The frame is copied on the calling thread before this returns, so call it
     * from the camera's analysis executor, not the main thread, and close
     * [image] (or its CameraX `ImageProxy`) right after. [rotationDegrees] is the
     * clockwise turn that makes the image upright (CameraX's
     * `imageInfo.rotationDegrees`); the clip is turned upright on playback.
     */
    fun append(image: Image, rotationDegrees: Int = 0) {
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
     * is cropped, and a `HARDWARE` bitmap is copied to software first. The
     * pixels are copied on the calling thread before this returns, so keep it
     * off the main thread too.
     */
    fun append(bitmap: Bitmap) {
        val frame = try {
            bitmap.toColorFrame()
        } catch (e: Exception) {
            // A recycled bitmap, or one that cannot be copied: skip this frame.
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
    suspend fun finish(): ByteArray? {
        if (!finished.compareAndSet(false, true)) return null
        return try {
            recorder.finish()
        } finally {
            onFinished()
        }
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
 * Each recorder encodes on a background thread of its own (`deepidv-clip`)
 * that exits after a few idle seconds. That thread is the only thing that
 * frees itself: **always call [MovementReplayRecorder.finish], in a `finally`**,
 * because an abandoned recorder keeps a hardware encoder and a temporary video
 * of the applicant's face until it is garbage-collected.
 */
fun DeepIDVClient.makeMovementReplayRecorder(): MovementReplayRecorder =
    MovementReplayRecorder(
        recorder = LivenessClipRecorder(
            MediaCodecClipEncoder.Factory,
            retiringSingleThread("deepidv-clip").asCoroutineDispatcher(),
        ),
    )
