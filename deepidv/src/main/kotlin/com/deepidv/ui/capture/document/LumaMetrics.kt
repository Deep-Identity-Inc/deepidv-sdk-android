package com.deepidv.ui.capture.document

import com.deepidv.ui.capture.LumaPlane
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Focus and glare read off the luma plane inside a document's box.
 *
 * Strided, so the cost per frame stays roughly constant whatever the sensor's
 * resolution: [stride] samples about 160 positions across the box.
 */
internal object LumaMetrics {

    /**
     * Variance of the 4-neighbour Laplacian over the box.
     *
     * A sharp image has strong second derivatives scattered through it and a
     * blurred one does not, so the spread of the response separates the two
     * without needing to know anything about the scene. Larger is sharper.
     */
    fun sharpness(plane: LumaPlane, box: NormRect, stride: Int): Double {
        val bounds = Bounds.of(plane, box) ?: return 0.0
        var count = 0
        var sum = 0.0
        var sumSquares = 0.0

        var y = max(1, bounds.top)
        while (y < min(bounds.bottom, plane.height - 1)) {
            var x = max(1, bounds.left)
            while (x < min(bounds.right, plane.width - 1)) {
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

    /** Share of the box's samples that are blown out (luma at or above [GLARE_LUMA]), 0–1. */
    fun glare(plane: LumaPlane, box: NormRect, stride: Int): Double {
        val bounds = Bounds.of(plane, box) ?: return 0.0
        var count = 0
        var blown = 0

        var y = bounds.top
        while (y < bounds.bottom) {
            var x = bounds.left
            while (x < bounds.right) {
                count++
                if (plane.at(x, y) >= GLARE_LUMA) blown++
                x += stride
            }
            y += stride
        }
        return if (count == 0) 0.0 else blown.toDouble() / count
    }

    /** The sampling step for [box]: about 160 positions across it, never finer than every other pixel. */
    fun stride(plane: LumaPlane, box: NormRect): Int {
        val widthPx = (box.width * plane.width).toInt()
        return max(2, widthPx / SAMPLES_ACROSS)
    }

    /** Luminance at which a pixel counts as blown out. */
    private const val GLARE_LUMA = 245

    /** Roughly how many positions to sample across the box's width. */
    private const val SAMPLES_ACROSS = 160

    /** [box] in pixels of [plane], right/bottom exclusive, clipped to the plane. */
    private class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        companion object {
            fun of(plane: LumaPlane, box: NormRect): Bounds? {
                val left = floor(box.left * plane.width).toInt().coerceIn(0, plane.width)
                val top = floor(box.top * plane.height).toInt().coerceIn(0, plane.height)
                val right = ceil(box.right * plane.width).toInt().coerceIn(0, plane.width)
                val bottom = ceil(box.bottom * plane.height).toInt().coerceIn(0, plane.height)
                return if (left < right && top < bottom) Bounds(left, top, right, bottom) else null
            }
        }
    }
}
