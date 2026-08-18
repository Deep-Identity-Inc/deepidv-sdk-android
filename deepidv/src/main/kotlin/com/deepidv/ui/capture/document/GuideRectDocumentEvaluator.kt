package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.LumaPlane
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Measures a document by looking for its four edges along the guide rectangle.
 *
 * No detection model and no extra dependency: a card held inside the cut-out
 * puts a straight, high-contrast edge along each of the four borders, and an
 * empty desk does not. That single observation is enough to gate guided capture,
 * where the person is being told where to put the document anyway.
 *
 * It is not a document detector in the general sense — it will not find a card
 * lying anywhere in frame, and it can be fooled by a strong rectangular pattern
 * behind the guide. Good enough for the job it has; when something better is
 * wanted, implement [DocumentFrameEvaluator] and nothing else changes.
 *
 * Everything is read off the luminance plane at a stride, so cost per frame is
 * roughly constant regardless of the sensor's resolution.
 */
internal class GuideRectDocumentEvaluator(
    /** Gradient magnitude, 0–255, at which a pixel counts as sitting on an edge. */
    private val edgeThreshold: Int = 40,
    /** Share of a border's sample positions that must be on an edge for it to count. */
    private val borderCoverage: Double = 0.35,
) : DocumentFrameEvaluator {

    override fun quality(
        frame: CameraFrame,
        type: DocumentType,
        guide: GuideRect,
    ): CaptureQuality {
        val plane = frame.luma ?: return NOT_DETECTED
        if (plane.width < MIN_PLANE || plane.height < MIN_PLANE) return NOT_DETECTED

        // The guide was measured on the screen; the preview is centre-cropped to
        // fill it, so the same rectangle sits somewhere else in the full frame.
        val framed = guide.inFrame(plane.width, plane.height)

        // One pixel of margin on every side: the gradient test reads its
        // neighbours, and treating off-plane as black would ring the frame in
        // edges that are not there.
        val left = (framed.left * plane.width).roundToInt().coerceIn(1, plane.width - 3)
        val right = (framed.right * plane.width).roundToInt().coerceIn(left + 1, plane.width - 2)
        val top = (framed.top * plane.height).roundToInt().coerceIn(1, plane.height - 3)
        val bottom = (framed.bottom * plane.height).roundToInt().coerceIn(top + 1, plane.height - 2)

        val guideWidth = right - left
        val guideHeight = bottom - top
        val stride = max(2, guideWidth / SAMPLES_ACROSS)
        val band = max(1, (BAND_FRACTION * max(guideWidth, guideHeight)).roundToInt())

        val detected = bordersCovered(plane, left, top, right, bottom, stride, band)
        val box = edgeBounds(plane, left, top, right, bottom, stride)
            ?: return CaptureQuality(documentDetected = false)

        val boxWidth = box.right - box.left
        val boxHeight = box.bottom - box.top
        return CaptureQuality(
            documentDetected = detected,
            fillRatio = boxWidth.toDouble() / plane.width,
            aspectRatio = if (min(boxWidth, boxHeight) > 0) {
                max(boxWidth, boxHeight).toDouble() / min(boxWidth, boxHeight)
            } else {
                0.0
            },
            sharpness = sharpness(plane, box, stride),
            glareRatio = glareRatio(plane, box, stride),
            center = Offset(
                x = (box.left + boxWidth / 2.0) / plane.width,
                y = (box.top + boxHeight / 2.0) / plane.height,
            ),
        )
    }

    /**
     * Whether all four guide borders have an edge running along them.
     *
     * All four rather than most: three edges and an open side is a document
     * hanging out of frame, which is exactly the case the fit hint exists for.
     */
    private fun bordersCovered(
        plane: LumaPlane,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        stride: Int,
        band: Int,
    ): Boolean {
        val horizontal = intArrayOf(top, bottom).all { edgeY ->
            coverage(left, right, stride) { x ->
                (edgeY - band..edgeY + band).any { y -> isEdge(plane, x, y) }
            } >= borderCoverage
        }
        if (!horizontal) return false

        return intArrayOf(left, right).all { edgeX ->
            coverage(top, bottom, stride) { y ->
                (edgeX - band..edgeX + band).any { x -> isEdge(plane, x, y) }
            } >= borderCoverage
        }
    }

    /** Share of the sampled positions in `[from, to]` for which [hit] holds. */
    private inline fun coverage(from: Int, to: Int, stride: Int, hit: (Int) -> Boolean): Double {
        var samples = 0
        var hits = 0
        var position = from
        while (position <= to) {
            samples++
            if (hit(position)) hits++
            position += stride
        }
        return if (samples == 0) 0.0 else hits.toDouble() / samples
    }

    /**
     * The tightest box around the edge pixels inside the guide, grown by a tenth.
     *
     * The growth compensates for the stride: a sampled scan lands up to one step
     * short of the true edge on each side, and a box that is slightly too small
     * reads as a document held further away than it is.
     */
    private fun edgeBounds(
        plane: LumaPlane,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        stride: Int,
    ): Bounds? {
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var maxY = Int.MIN_VALUE

        var y = top
        while (y <= bottom) {
            var x = left
            while (x <= right) {
                if (isEdge(plane, x, y)) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
                x += stride
            }
            y += stride
        }
        if (minX > maxX || minY > maxY) return null

        val growX = ((maxX - minX) * BOX_GROWTH / 2).roundToInt()
        val growY = ((maxY - minY) * BOX_GROWTH / 2).roundToInt()
        return Bounds(
            left = (minX - growX).coerceAtLeast(0),
            top = (minY - growY).coerceAtLeast(0),
            right = (maxX + growX).coerceAtMost(plane.width - 1),
            bottom = (maxY + growY).coerceAtMost(plane.height - 1),
        )
    }

    /**
     * Variance of the Laplacian over the document.
     *
     * A sharp image has strong second derivatives scattered through it and a
     * blurred one does not, so the spread of the response separates the two
     * without needing to know anything about the scene.
     */
    private fun sharpness(plane: LumaPlane, box: Bounds, stride: Int): Double {
        var count = 0
        var sum = 0.0
        var sumSquares = 0.0

        var y = max(1, box.top)
        while (y <= min(box.bottom, plane.height - 2)) {
            var x = max(1, box.left)
            while (x <= min(box.right, plane.width - 2)) {
                val laplacian = (
                    plane.at(x - 1, y) + plane.at(x + 1, y) +
                        plane.at(x, y - 1) + plane.at(x, y + 1) -
                        4 * plane.at(x, y)
                    ).toDouble()
                count++
                sum += laplacian
                sumSquares += laplacian * laplacian
                x += stride
            }
            y += stride
        }
        if (count == 0) return 0.0
        val mean = sum / count
        return (sumSquares / count - mean * mean).coerceAtLeast(0.0)
    }

    /** Share of the document's samples that are effectively blown out. */
    private fun glareRatio(plane: LumaPlane, box: Bounds, stride: Int): Double {
        var count = 0
        var blown = 0

        var y = box.top
        while (y <= box.bottom) {
            var x = box.left
            while (x <= box.right) {
                count++
                if (plane.at(x, y) >= GLARE_LUMA) blown++
                x += stride
            }
            y += stride
        }
        return if (count == 0) 0.0 else blown.toDouble() / count
    }

    /**
     * Whether the pixel sits on an edge, from the sum of the horizontal and
     * vertical central differences — a Sobel without the smoothing pass, which
     * costs four reads instead of twelve and is plenty for a straight card edge.
     */
    private fun isEdge(plane: LumaPlane, x: Int, y: Int): Boolean {
        if (x < 1 || y < 1 || x > plane.width - 2 || y > plane.height - 2) return false
        val horizontal = abs(plane.at(x + 1, y) - plane.at(x - 1, y))
        val vertical = abs(plane.at(x, y + 1) - plane.at(x, y - 1))
        return horizontal + vertical >= edgeThreshold
    }

    private class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private companion object {
        val NOT_DETECTED = CaptureQuality(documentDetected = false)

        /** Roughly how many positions to sample across the guide's width. */
        const val SAMPLES_ACROSS = 160

        /** Half-thickness of a border band, as a fraction of the guide's longest side. */
        const val BAND_FRACTION = 0.04

        /** How much the measured box is grown to make up for the sampling stride. */
        const val BOX_GROWTH = 0.10

        /** Luminance at which a pixel counts as blown out. */
        const val GLARE_LUMA = 245

        /** Below this a plane is too small for any of the above to mean anything. */
        const val MIN_PLANE = 8
    }
}
