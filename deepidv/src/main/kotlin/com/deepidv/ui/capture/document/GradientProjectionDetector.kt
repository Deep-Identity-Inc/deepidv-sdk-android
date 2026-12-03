package com.deepidv.ui.capture.document

import com.deepidv.ui.capture.LumaPlane
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds a card-shaped rectangle anywhere in the frame from its straight edges.
 *
 * A document's four sides are long, straight, axis-aligned edges, so they stand
 * out as peaks when the frame's gradients are summed down its columns and along
 * its rows. The search:
 *
 * 1. box-averages the plane down until its long side is at most [maxSide];
 * 2. runs a 3×3 Sobel over it;
 * 3. sums `|gx|` down each column (where the gradient is mostly horizontal) and
 *    `|gy|` along each row (where it is mostly vertical), smoothed 3 taps;
 * 4. keeps the [peaks] strongest local maxima of each profile (3 px apart);
 * 5. scores every rectangle those peaks can make that spans at least
 *    [minSpanX]/[minSpanY] of the frame and has a pixel aspect in [aspectRange]:
 *    each side's coverage is the share of its samples (between the other two
 *    sides, in a ±1 px band) whose gradient runs across that side, at least
 *    [edgeThreshold] strong and with the side's sign; the score is the weakest
 *    side's coverage;
 * 6. returns the best (ties to the larger), or `null` under [minConfidence].
 *
 * The sign is what tells an edge from texture: a real side is dark-to-light (or
 * light-to-dark) the whole way along, while noise strong enough to pass the
 * threshold flips sign at random and covers at most about half of any line.
 *
 * Unlike iOS's Vision rectangles, a card cut off by the frame edge has no fourth
 * edge and is not found — which reads as "fill the frame", the right guidance.
 * Axis-aligned only: a card tilted more than a few degrees smears its peaks and
 * scores low until it is straightened, which the jitter and aspect gates want
 * anyway.
 *
 * Tuned on the synthetic fixtures in `GradientProjectionDetectorTest`; the
 * final values are the defaults below. [edgeThreshold] is on the Sobel scale
 * (a step of `s` grey levels reads as `4s`) and [minConfidence] is a coverage.
 * The starting values (48 and 0.5) let `±60` per-pixel noise through at
 * 0.63–0.67; at **[edgeThreshold] = 100** that noise scores 0.49–0.53 (seeds 1–5)
 * while a 30-level card edge under `±8` noise scores 0.96–0.98, and
 * **[minConfidence] = 0.75** sits between the two.
 *
 * Holds scratch buffers between frames so a steady stream allocates nothing but
 * its results; [detect] is synchronised, so one instance may be shared, but
 * frames are measured one at a time.
 */
internal class GradientProjectionDetector(
    val maxSide: Int = 320,
    val peaks: Int = 6,
    val minSpanX: Double = 0.2,
    val minSpanY: Double = 0.12,
    val aspectRange: ClosedFloatingPointRange<Double> = 1.0..2.0,
    val edgeThreshold: Int = 100,
    val minConfidence: Double = 0.75,
    val portraitMargin: Double = 1.15,
) : DocumentDetector {

    private var luma = IntArray(0)
    private var gx = IntArray(0)
    private var gy = IntArray(0)
    private var columns = IntArray(0)
    private var rows = IntArray(0)
    private var smoothColumns = IntArray(0)
    private var smoothRows = IntArray(0)
    private val columnPeaks = IntArray(peaks)
    private val rowPeaks = IntArray(peaks)
    private val columnEdges = DoubleArray(peaks)
    private val rowEdges = DoubleArray(peaks)

    @Synchronized
    override fun detect(plane: LumaPlane): DocumentDetection? {
        if (plane.width < MIN_SIDE || plane.height < MIN_SIDE) return null
        val factor = (max(plane.width, plane.height) + maxSide - 1) / max(1, maxSide)
        val w = plane.width / factor
        val h = plane.height / factor
        if (w < MIN_SIDE || h < MIN_SIDE) return null

        reserve(w, h)
        downscale(plane, factor, w, h)
        sobel(w, h)
        project(w, h)
        val columnCount = findPeaks(smoothColumns, w, columnPeaks, columnEdges)
        val rowCount = findPeaks(smoothRows, h, rowPeaks, rowEdges)
        if (columnCount < 2 || rowCount < 2) return null

        var bestScore = 0.0
        var bestArea = 0.0
        var bestLeft = -1
        var bestRight = -1
        var bestTop = -1
        var bestBottom = -1
        for (l in 0 until columnCount - 1) {
            for (r in l + 1 until columnCount) {
                val width = columnEdges[r] - columnEdges[l]
                if (width / w < minSpanX) continue
                for (t in 0 until rowCount - 1) {
                    for (b in t + 1 until rowCount) {
                        val height = rowEdges[b] - rowEdges[t]
                        if (height / h < minSpanY) continue
                        val aspect = max(width, height) / min(width, height)
                        if (aspect !in aspectRange) continue

                        val area = width * height
                        // A side below the best so far cannot win, even on a tie.
                        val floor = bestScore
                        var score = verticalCoverage(columnPeaks[l], rowPeaks[t], rowPeaks[b], w)
                        if (score < floor) continue
                        score = min(score, verticalCoverage(columnPeaks[r], rowPeaks[t], rowPeaks[b], w))
                        if (score < floor) continue
                        score = min(score, horizontalCoverage(rowPeaks[t], columnPeaks[l], columnPeaks[r], w, h))
                        if (score < floor) continue
                        score = min(score, horizontalCoverage(rowPeaks[b], columnPeaks[l], columnPeaks[r], w, h))
                        if (score < floor) continue

                        if (score > bestScore || (score == bestScore && area > bestArea)) {
                            bestScore = score
                            bestArea = area
                            bestLeft = l
                            bestRight = r
                            bestTop = t
                            bestBottom = b
                        }
                    }
                }
            }
        }
        if (bestLeft < 0 || bestScore < minConfidence) return null

        val left = columnEdges[bestLeft] * factor
        val right = columnEdges[bestRight] * factor
        val top = rowEdges[bestTop] * factor
        val bottom = rowEdges[bestBottom] * factor
        return DocumentDetection(
            box = NormRect(
                left = (left / plane.width).coerceIn(0.0, 1.0),
                top = (top / plane.height).coerceIn(0.0, 1.0),
                right = (right / plane.width).coerceIn(0.0, 1.0),
                bottom = (bottom / plane.height).coerceIn(0.0, 1.0),
            ),
            isPortrait = bottom - top > (right - left) * portraitMargin,
            confidence = bestScore,
        )
    }

    /** Grows the scratch buffers to fit a [w]×[h] working plane; never shrinks them. */
    private fun reserve(w: Int, h: Int) {
        val pixels = w * h
        if (luma.size < pixels) {
            luma = IntArray(pixels)
            gx = IntArray(pixels)
            gy = IntArray(pixels)
        }
        if (columns.size < w) {
            columns = IntArray(w)
            smoothColumns = IntArray(w)
        }
        if (rows.size < h) {
            rows = IntArray(h)
            smoothRows = IntArray(h)
        }
    }

    /** Averages [factor]×[factor] blocks of [plane] into the [w]×[h] working plane. */
    private fun downscale(plane: LumaPlane, factor: Int, w: Int, h: Int) {
        val bytes = plane.bytes
        val stride = plane.rowStride
        if (factor == 1) {
            for (y in 0 until h) {
                val from = y * stride
                val to = y * w
                for (x in 0 until w) luma[to + x] = bytes[from + x].toInt() and 0xFF
            }
            return
        }
        val block = factor * factor
        for (y in 0 until h) {
            for (x in 0 until w) {
                var total = 0
                for (dy in 0 until factor) {
                    val row = (y * factor + dy) * stride + x * factor
                    for (dx in 0 until factor) total += bytes[row + dx].toInt() and 0xFF
                }
                luma[y * w + x] = total / block
            }
        }
    }

    /** 3×3 Sobel into [gx]/[gy]; the one-pixel border has no full neighbourhood and reads 0. */
    private fun sobel(w: Int, h: Int) {
        for (x in 0 until w) {
            gx[x] = 0
            gy[x] = 0
            gx[(h - 1) * w + x] = 0
            gy[(h - 1) * w + x] = 0
        }
        for (y in 1 until h - 1) {
            gx[y * w] = 0
            gy[y * w] = 0
            gx[y * w + w - 1] = 0
            gy[y * w + w - 1] = 0
            val above = (y - 1) * w
            val here = y * w
            val below = (y + 1) * w
            for (x in 1 until w - 1) {
                val a = luma[above + x - 1]
                val b = luma[above + x]
                val c = luma[above + x + 1]
                val d = luma[here + x - 1]
                val f = luma[here + x + 1]
                val g = luma[below + x - 1]
                val k = luma[below + x]
                val i = luma[below + x + 1]
                gx[here + x] = (c + 2 * f + i) - (a + 2 * d + g)
                gy[here + x] = (g + 2 * k + i) - (a + 2 * b + c)
            }
        }
    }

    /** Column and row gradient profiles, each smoothed with a 3-tap window (kept as a sum). */
    private fun project(w: Int, h: Int) {
        columns.fill(0, 0, w)
        rows.fill(0, 0, h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val horizontal = abs(gx[row + x])
                val vertical = abs(gy[row + x])
                if (horizontal > vertical) {
                    columns[x] += horizontal
                } else if (vertical > horizontal) {
                    rows[y] += vertical
                }
            }
        }
        smooth(columns, smoothColumns, w)
        smooth(rows, smoothRows, h)
    }

    private fun smooth(profile: IntArray, into: IntArray, n: Int) {
        for (i in 0 until n) {
            val before = if (i > 0) profile[i - 1] else 0
            val after = if (i < n - 1) profile[i + 1] else 0
            into[i] = before + profile[i] + after
        }
    }

    /**
     * The up-to-[peaks] strongest local maxima of [profile], at least
     * [PEAK_RADIUS] + 1 apart, sorted by position into [indices]; [edges] gets
     * each one's sub-pixel edge coordinate. Returns how many were found.
     */
    private fun findPeaks(profile: IntArray, n: Int, indices: IntArray, edges: DoubleArray): Int {
        var count = 0
        while (count < peaks) {
            var best = -1
            for (i in 0 until n) {
                val value = profile[i]
                if (value <= 0 || (best >= 0 && value <= profile[best])) continue
                if (!isLocalMax(profile, n, i) || isSuppressed(indices, count, i)) continue
                best = i
            }
            if (best < 0) break
            indices[count++] = best
        }
        indices.sort(0, count)
        for (k in 0 until count) edges[k] = edgeAt(profile, n, indices[k])
        return count
    }

    private fun isLocalMax(profile: IntArray, n: Int, i: Int): Boolean {
        for (j in max(0, i - PEAK_RADIUS)..min(n - 1, i + PEAK_RADIUS)) {
            if (profile[j] > profile[i]) return false
        }
        return true
    }

    private fun isSuppressed(indices: IntArray, count: Int, i: Int): Boolean {
        for (k in 0 until count) if (abs(indices[k] - i) <= PEAK_RADIUS) return true
        return false
    }

    /**
     * Where the edge under peak [i] sits, in pixel coordinates (pixel `i` spans
     * `[i, i + 1)`): a parabola through the peak and its neighbours, so a step
     * that lights two Sobel columns equally lands on the boundary between them.
     */
    private fun edgeAt(profile: IntArray, n: Int, i: Int): Double {
        if (i <= 0 || i >= n - 1) return i + 0.5
        val before = profile[i - 1].toDouble()
        val here = profile[i].toDouble()
        val after = profile[i + 1].toDouble()
        val curvature = before - 2 * here + after
        val offset = if (curvature < 0) ((before - after) / (2 * curvature)).coerceIn(-0.5, 0.5) else 0.0
        return i + offset + 0.5
    }

    /** Coverage of the vertical side at column [x], between rows [top] and [bottom]. */
    private fun verticalCoverage(x: Int, top: Int, bottom: Int, w: Int): Double {
        var samples = 0
        var rising = 0
        var falling = 0
        for (y in top + CORNER_GAP..bottom - CORNER_GAP) {
            samples++
            var up = false
            var down = false
            for (bx in max(1, x - 1)..min(w - 2, x + 1)) {
                val across = gx[y * w + bx]
                if (abs(across) <= abs(gy[y * w + bx])) continue
                if (across >= edgeThreshold) up = true else if (across <= -edgeThreshold) down = true
            }
            if (up) rising++
            if (down) falling++
        }
        return if (samples == 0) 0.0 else max(rising, falling).toDouble() / samples
    }

    /** Coverage of the horizontal side at row [y], between columns [left] and [right]. */
    private fun horizontalCoverage(y: Int, left: Int, right: Int, w: Int, h: Int): Double {
        var samples = 0
        var rising = 0
        var falling = 0
        for (x in left + CORNER_GAP..right - CORNER_GAP) {
            samples++
            var up = false
            var down = false
            for (by in max(1, y - 1)..min(h - 2, y + 1)) {
                val across = gy[by * w + x]
                if (abs(across) <= abs(gx[by * w + x])) continue
                if (across >= edgeThreshold) up = true else if (across <= -edgeThreshold) down = true
            }
            if (up) rising++
            if (down) falling++
        }
        return if (samples == 0) 0.0 else max(rising, falling).toDouble() / samples
    }

    private companion object {
        /** Below this a plane (or its downscale) is too small to hold a card. */
        const val MIN_SIDE = 8

        /** Peaks closer than this (plus one) are the same edge. */
        const val PEAK_RADIUS = 3

        /** Samples this close to a corner belong to the crossing side, so are skipped. */
        const val CORNER_GAP = 2
    }
}
