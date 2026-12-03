package com.deepidv.ui.capture.face

import com.deepidv.ui.capture.selfie.FaceQuality
import kotlin.math.hypot

/**
 * A detected face's bounding box, in pixels of the upright frame.
 *
 * A plain type rather than `android.graphics.Rect`, which is a stub on the JVM,
 * so the mapping below can be tested without a device.
 */
internal data class FaceBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/**
 * Scales ML Kit's face width onto the scale the iOS thresholds were tuned on.
 *
 * ML Kit's box is not Vision's; iOS thresholds were tuned on Vision widths.
 * `// TODO(device): derive from paired Vision/ML Kit fixtures at known distances (spec §5); keep selfie, liveness and faceProbe on this one constant.`
 */
internal const val FACE_WIDTH_CALIBRATION: Double = 1.0

/**
 * Turns the boxes a detector found into one [FaceQuality] reading.
 *
 * The frame's dimensions are given in sensor orientation, as the camera delivers
 * them; the boxes are in the upright frame (ML Kit reports them after applying
 * the rotation), so width and height swap when the sensor is sideways.
 *
 * Mirrors iOS `VisionFaceFrameEvaluator`: the widest face leads (the subject,
 * if others stray in), width is its share of the upright frame width, and the
 * offset is the distance of its centre from the frame centre in normalised
 * units. [widthCalibration] scales the width only, never the offset.
 */
internal fun faceQuality(
    boxes: List<FaceBox>,
    imageWidth: Int,
    imageHeight: Int,
    rotationDegrees: Int,
    widthCalibration: Double = FACE_WIDTH_CALIBRATION,
): FaceQuality {
    val primary = boxes.maxByOrNull { it.width } ?: return FaceQuality(faceCount = 0)
    val sideways = rotationDegrees % 180 == 90
    val width = (if (sideways) imageHeight else imageWidth).toDouble()
    val height = (if (sideways) imageWidth else imageHeight).toDouble()
    return FaceQuality(
        faceCount = boxes.size,
        faceWidthRatio = primary.width / width * widthCalibration,
        centerOffset = hypot(primary.centerX / width - 0.5, primary.centerY / height - 0.5),
    )
}
