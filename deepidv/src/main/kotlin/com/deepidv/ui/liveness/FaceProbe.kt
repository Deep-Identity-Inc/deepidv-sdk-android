package com.deepidv.ui.liveness

import android.graphics.Bitmap
import android.media.Image
import com.deepidv.DeepIDVClient
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.face.FaceDetectors
import com.deepidv.ui.capture.face.MlKitFaceFrameEvaluator
import com.deepidv.ui.capture.image.toColorFrame
import com.deepidv.ui.capture.selfie.FaceFrameEvaluator
import com.deepidv.ui.capture.selfie.FaceQuality
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A single face-geometry reading for one camera frame: enough to drive a
 * "center your face, now move closer" UI without any ML Kit code. Produced by
 * [DeepIDVClient.faceProbe].
 */
@ConsistentCopyVisibility
data class FaceProbe internal constructor(
    /** Faces detected in the frame. Want exactly 1 before capturing. */
    val faceCount: Int,
    /** Face width ÷ frame width, 0–1. The proximity signal: larger = closer. */
    val widthRatio: Double,
    /** Distance of the face center from the frame center, 0–1. 0 = centered. */
    val centerOffset: Double,
) {

    internal constructor(quality: FaceQuality) : this(
        faceCount = quality.faceCount,
        widthRatio = quality.faceWidthRatio,
        centerOffset = quality.centerOffset,
    )

    companion object {
        /** `centerOffset ≤ this` counts as centered (matches the SDK's own flow). */
        const val CENTERED_MAX_OFFSET = 0.20

        /** `widthRatio ≥ this` is close enough to start the move-closer capture. */
        const val CENTERED_MIN_WIDTH = 0.25

        /** `widthRatio` at "fully close": the top of the move-closer range. */
        const val CLOSE_TARGET_WIDTH = 0.55

        /** No face found, or the frame could not be read. */
        internal val NO_FACE = FaceProbe(FaceQuality(faceCount = 0))
    }
}

/**
 * On-device face detection for one camera frame: stateless and local (no
 * network, no session). Call it per frame in your own capture loop to drive a
 * "center your face, move closer" UI and decide when to grab a
 * [DeepIDVClient.checkMovementLiveness] frame (for example, capture each time
 * [FaceProbe.widthRatio] crosses the next step between
 * [FaceProbe.CENTERED_MIN_WIDTH] and [FaceProbe.CLOSE_TARGET_WIDTH]).
 *
 * Unlike the synchronous iOS `faceProbe`, this is a `suspend` function, because
 * the detector is asynchronous. It is main-safe: the pixels are copied and
 * measured off the caller's thread. [rotationDegrees] is the clockwise turn
 * that makes [image] upright. The pixels are copied before detection starts,
 * so [image] may be recycled as soon as the call returns or is cancelled. A
 * `HARDWARE` bitmap is copied to software first. A frame that cannot be read,
 * or a detector that does not answer within 2 seconds, gives a probe with no
 * face rather than an error. Cancelling stops the call promptly.
 */
suspend fun DeepIDVClient.faceProbe(image: Bitmap, rotationDegrees: Int = 0): FaceProbe =
    probeFace(Dispatchers.Default, { image.toColorFrame(rotationDegrees) }, evaluator = sharedEvaluator)

/**
 * [faceProbe] for a camera frame in `ImageFormat.YUV_420_888`; any other format
 * reads as no face.
 *
 * A CameraX analyzer passes `proxy.image!!` and `proxy.imageInfo.rotationDegrees`.
 * The frame is copied before detection starts, so the proxy may be closed as
 * soon as this returns or is cancelled, for example in a `finally`.
 */
suspend fun DeepIDVClient.faceProbe(image: Image, rotationDegrees: Int): FaceProbe =
    probeFace(Dispatchers.Default, { image.toColorFrame(rotationDegrees) }, evaluator = sharedEvaluator)

/** How long one probe waits for a reading; the ML Kit evaluator's own wait matches. */
private val PROBE_TIMEOUT = 2.seconds

/**
 * Process-wide and never closed: closing it would close [FaceDetectors.shared].
 * Created on first use, so nothing touches ML Kit until a probe runs.
 */
private val sharedEvaluator: FaceFrameEvaluator by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
    MlKitFaceFrameEvaluator(detector = FaceDetectors.shared)
}

/**
 * Copies the caller's pixels with [copy] and measures them with [evaluator],
 * both on [dispatcher], and maps the reading to a [FaceProbe].
 *
 * The copy has no suspension point, and `withContext` returns only once its
 * block has finished, so the caller's pixels are never read after this
 * returns, cancelled or not. The blocking measurement is interruptible: a
 * cancel or [timeout] interrupts it. Any failure, an unreadable frame or a
 * timeout gives [FaceProbe.NO_FACE]; cancellation is rethrown.
 */
internal suspend fun probeFace(
    dispatcher: CoroutineDispatcher,
    copy: () -> ColorFrame?,
    timeout: Duration = PROBE_TIMEOUT,
    evaluator: FaceFrameEvaluator,
): FaceProbe = try {
    withContext(dispatcher) {
        val frame = copy() ?: return@withContext FaceProbe.NO_FACE
        val quality = withTimeoutOrNull(timeout) {
            runInterruptible { evaluator.quality(CameraFrame(index = 0, color = frame)) }
        }
        quality?.let(::FaceProbe) ?: FaceProbe.NO_FACE
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    FaceProbe.NO_FACE
}
