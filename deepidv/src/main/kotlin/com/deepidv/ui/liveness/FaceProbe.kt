package com.deepidv.ui.liveness

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import com.deepidv.DeepIDVClient
import com.deepidv.ui.capture.face.FaceBox
import com.deepidv.ui.capture.face.FaceDetectors
import com.deepidv.ui.capture.face.faceQuality
import com.deepidv.ui.capture.selfie.FaceQuality
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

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
 * the detector is asynchronous. It is main-safe: detection runs off the
 * caller's thread. [rotationDegrees] is the clockwise turn that makes [image]
 * upright. Keep [image] unrecycled until the call returns; the call waits for
 * the detector to let go of it even when cancelled. A frame that cannot be read
 * gives a probe with no face rather than an error.
 */
suspend fun DeepIDVClient.faceProbe(image: Bitmap, rotationDegrees: Int = 0): FaceProbe =
    probeFace(Dispatchers.Default) {
        detect(InputImage.fromBitmap(image, rotationDegrees), image.width, image.height, rotationDegrees)
    }

/**
 * [faceProbe] for a camera frame in `ImageFormat.YUV_420_888`; any other format
 * reads as no face.
 *
 * A CameraX analyzer passes `proxy.image!!` and `proxy.imageInfo.rotationDegrees`,
 * and closes the proxy only after this returns. The call waits for the detector
 * to let go of the image even when cancelled, so closing it in a `finally` is safe.
 */
suspend fun DeepIDVClient.faceProbe(image: Image, rotationDegrees: Int): FaceProbe =
    probeFace(Dispatchers.Default) {
        if (image.format != ImageFormat.YUV_420_888) return@probeFace FaceQuality(faceCount = 0)
        detect(InputImage.fromMediaImage(image, rotationDegrees), image.width, image.height, rotationDegrees)
    }

/**
 * Runs [measure] on [dispatcher] and maps its reading to a [FaceProbe]. Any
 * failure gives [FaceProbe.NO_FACE]; cancellation is rethrown.
 */
internal suspend fun probeFace(
    dispatcher: CoroutineDispatcher,
    measure: suspend () -> FaceQuality,
): FaceProbe = try {
    withContext(dispatcher) { FaceProbe(measure()) }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    FaceProbe.NO_FACE
}

/**
 * Detects faces in [input] with the shared detector and measures the widest.
 * The wait is not abandoned on cancellation: the caller's pixels must stay
 * valid until the detector is done with them. Cancellation is honoured as soon
 * as the reading arrives.
 */
private suspend fun detect(input: InputImage, width: Int, height: Int, rotationDegrees: Int): FaceQuality {
    val faces = withContext(NonCancellable) { awaitFaces(input) }
    currentCoroutineContext().ensureActive()
    return faceQuality(faces.map { it.toFaceBox() }, width, height, rotationDegrees)
}

private suspend fun awaitFaces(input: InputImage): List<Face> = suspendCancellableCoroutine { cont ->
    FaceDetectors.shared.process(input).addOnCompleteListener(Runnable::run) { task ->
        val error = task.exception
        when {
            error != null -> cont.resumeWithException(error)
            // The detector's own cancel is a failed reading, not the caller's cancellation.
            task.isCanceled -> cont.resumeWithException(IllegalStateException())
            else -> cont.resume(task.result)
        }
    }
}

private fun Face.toFaceBox(): FaceBox {
    val r = boundingBox
    return FaceBox(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
}
