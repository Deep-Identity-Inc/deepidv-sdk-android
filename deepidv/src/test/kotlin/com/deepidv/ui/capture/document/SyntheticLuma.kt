package com.deepidv.ui.capture.document

import com.deepidv.ui.capture.LumaPlane
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Greyscale frames drawn by hand for the document detector and its metrics.
 *
 * Synthetic rather than photos: an edge detector's behaviour is only checkable
 * when the answer is known exactly, and a photo of a real card would make every
 * assertion a tolerance argument.
 */
internal object SyntheticLuma {

    /**
     * A [width]×[height] plane of [background] with [card] (normalised, top-left
     * origin, clipped to the plane) filled with [fill].
     *
     * [lines] are rows that get a full-width, three-pixel stripe of [fill] — a
     * table edge or a bright line with no card behind it. [noise] adds uniform
     * per-pixel noise in `±noise` (seeded by [seed], so every run is the same
     * frame), standing in for scene texture and sensor grain; [blur] is then a
     * box blur of that radius over everything, standing in for a lens out of
     * focus.
     */
    fun card(
        width: Int = 320,
        height: Int = 240,
        card: NormRect?,
        background: Int = 40,
        fill: Int = 200,
        noise: Int = 0,
        seed: Int = 1,
        lines: List<Int> = emptyList(),
        blur: Int = 0,
    ): LumaPlane {
        val pixels = IntArray(width * height) { background }

        if (card != null) {
            val left = (card.left * width).roundToInt().coerceIn(0, width)
            val right = (card.right * width).roundToInt().coerceIn(0, width)
            val top = (card.top * height).roundToInt().coerceIn(0, height)
            val bottom = (card.bottom * height).roundToInt().coerceIn(0, height)
            for (y in top until bottom) {
                for (x in left until right) pixels[y * width + x] = fill
            }
        }

        for (line in lines) {
            for (y in (line - 1)..(line + 1)) {
                if (y !in 0 until height) continue
                for (x in 0 until width) pixels[y * width + x] = fill
            }
        }

        if (noise > 0) {
            val random = Random(seed)
            for (i in pixels.indices) pixels[i] += random.nextInt(-noise, noise + 1)
        }

        val blurred = if (blur > 0) boxBlur(pixels, width, height, blur) else pixels
        val bytes = ByteArray(width * height) { blurred[it].coerceIn(0, 255).toByte() }
        return LumaPlane(width, height, width, bytes)
    }

    /** Fills [rect] (normalised, clipped) of a plane from [card] with [value], in place. */
    fun paint(plane: LumaPlane, rect: NormRect, value: Int) {
        val (left, top, right, bottom) = pixels(plane, rect)
        for (y in top until bottom) {
            for (x in left until right) plane.bytes[y * plane.rowStride + x] = value.toByte()
        }
    }

    /** Draws [rect]'s outline, [thickness] px wide just inside it, with [value], in place. */
    fun outline(plane: LumaPlane, rect: NormRect, value: Int, thickness: Int = 2) {
        val (left, top, right, bottom) = pixels(plane, rect)
        for (y in top until bottom) {
            for (x in left until right) {
                val onBorder = x < left + thickness || x >= right - thickness ||
                    y < top + thickness || y >= bottom - thickness
                if (onBorder) plane.bytes[y * plane.rowStride + x] = value.toByte()
            }
        }
    }

    /** The same pixels as [plane], in rows [padding] bytes longer than the width (filled with 255). */
    fun padded(plane: LumaPlane, padding: Int): LumaPlane {
        val stride = plane.width + padding
        val bytes = ByteArray(stride * plane.height) { 255.toByte() }
        for (y in 0 until plane.height) {
            System.arraycopy(plane.bytes, y * plane.rowStride, bytes, y * stride, plane.width)
        }
        return LumaPlane(plane.width, plane.height, stride, bytes)
    }

    private fun pixels(plane: LumaPlane, rect: NormRect): List<Int> = listOf(
        (rect.left * plane.width).roundToInt().coerceIn(0, plane.width),
        (rect.top * plane.height).roundToInt().coerceIn(0, plane.height),
        (rect.right * plane.width).roundToInt().coerceIn(0, plane.width),
        (rect.bottom * plane.height).roundToInt().coerceIn(0, plane.height),
    )

    /** A separable box blur of [radius], clamping at the borders. */
    private fun boxBlur(source: IntArray, width: Int, height: Int, radius: Int): IntArray {
        val across = IntArray(source.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var total = 0
                for (d in -radius..radius) total += source[y * width + (x + d).coerceIn(0, width - 1)]
                across[y * width + x] = total / (2 * radius + 1)
            }
        }
        val down = IntArray(source.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                var total = 0
                for (d in -radius..radius) total += across[(y + d).coerceIn(0, height - 1) * width + x]
                down[y * width + x] = total / (2 * radius + 1)
            }
        }
        return down
    }
}
