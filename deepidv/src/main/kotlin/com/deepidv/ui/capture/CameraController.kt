package com.deepidv.ui.capture

import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.selfie.FaceQuality
import kotlinx.coroutines.flow.Flow

/**
 * The greyscale plane of one camera frame, already turned upright.
 *
 * Only luminance is kept. Every gate the capture models apply — edges, focus,
 * glare, face size — reads brightness, so carrying the colour planes would be
 * three times the copying for nothing.
 *
 * [rowStride] is the distance between the starts of two rows in [bytes], which
 * the camera is free to pad beyond [width].
 */
internal class LumaPlane(
    val width: Int,
    val height: Int,
    val rowStride: Int,
    val bytes: ByteArray,
) {
    /** Luminance at ([x], [y]) as 0–255, or 0 when the point is off the plane. */
    fun at(x: Int, y: Int): Int {
        if (x < 0 || y < 0 || x >= width || y >= height) return 0
        return bytes[y * rowStride + x].toInt() and 0xFF
    }
}

/**
 * A colour camera frame as NV21, in sensor orientation.
 *
 * [rotationDegrees] is the clockwise turn that makes the image upright; pixels
 * are never rotated per frame. [nv21] is owned by the frame and never mutated
 * after construction.
 */
internal class ColorFrame(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val nv21: ByteArray,
    val timestampNanos: Long,
)

/**
 * One frame handed to an evaluator.
 *
 * Exactly one payload is populated. A live analysis frame carries [luma]; a
 * shutter press carries [jpeg]; a test or a preview carries a pre-baked quality
 * so a state machine can be driven without any pixels at all.
 */
internal class CameraFrame(
    /** Position in the stream, counted from zero. */
    val index: Int,
    /** The greyscale plane of a live analysis frame. */
    val luma: LumaPlane? = null,
    /**
     * A full-resolution still. Upright unless [jpegRotation] says otherwise: the
     * document camera hands over the capture's original bytes as stored.
     */
    val jpeg: ByteArray? = null,
    /** A document reading supplied directly, bypassing pixel analysis. */
    val syntheticQuality: CaptureQuality? = null,
    /** A face reading supplied directly, bypassing pixel analysis. */
    val syntheticFace: FaceQuality? = null,
    /** The colour NV21 frame, when the camera supplies one. */
    val color: ColorFrame? = null,
    /** The clockwise turn, in degrees, that stands [jpeg] upright; 0 when it already is. */
    val jpegRotation: Int = 0,
)

/**
 * The camera, reduced to what a capture model actually needs.
 *
 * Four members and no framework types, which is what lets the state machines run
 * on a plain JVM against a scripted stream. Everything about lenses, use cases
 * and lifecycles lives behind this.
 */
internal interface CameraController {

    /**
     * The live analysis stream. Cold: collection starts the delivery, and the
     * flow completes when [stop] is called or the camera closes on its own.
     */
    val frames: Flow<CameraFrame>

    /**
     * Opens the camera and begins delivering [frames].
     *
     * @throws com.deepidv.DeepIDVException when the camera cannot be opened.
     */
    suspend fun start()

    /** Closes the camera and completes [frames]. Safe to call more than once. */
    fun stop()

    /**
     * Takes a full-resolution still.
     *
     * @throws com.deepidv.DeepIDVException when the shutter produces no image.
     */
    suspend fun captureStill(): CameraFrame
}
