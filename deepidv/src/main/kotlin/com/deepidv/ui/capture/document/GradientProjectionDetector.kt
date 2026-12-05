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
 * 6. among the rectangles scoring at least [minConfidence] and within
 *    [TIE_WINDOW] of the best score, keeps those whose aspect is closest to the
 *    expected ones (within [ASPECT_WINDOW] of the closest) and returns the
 *    smallest — the innermost; `null` when none clears [minConfidence].
 *
 * Innermost because on clean edges every closed rectangle scores about 1: a card
 * lying on a sheet of paper, a placemat or inside a printed frame makes two
 * near-perfect rectangles, and the card is the inner one. The span and aspect
 * filters still apply, so a card's own printed photo box (too small, too square
 * for a card) cannot win.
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
 * The defaults were tuned on the synthetic fixtures in
 * `GradientProjectionDetectorTest` only and must be re-tuned on device (phase
 * gate, Task 23): real lenses, low light and textured surfaces are not modelled.
 * [edgeThreshold] is on the Sobel scale (a step of `s` grey levels reads as
 * `4s`) and [minConfidence] is a coverage.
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

    init {
        require(maxSide > 0)
        require(peaks >= 2)
    }

    private val columnPeaks = IntArray(peaks)
    private val rowPeaks = IntArray(peaks)
    private val columnEdges = DoubleArray(peaks)
    private val rowEdges = DoubleArray(peaks)

    // Every rectangle the peaks can make, at most C(peaks, 2)² of them.
    private val maxCandidates = (peaks * (peaks - 1) / 2).let { it * it }
    private val candidateScores = DoubleArray(maxCandidates)
    private val candidateAspects = DoubleArray(maxCandidates)
    private val candidateAreas = DoubleArray(maxCandidates)
    private val candidateSides = IntArray(maxCandidates * 4)

    override fun detect(plane: LumaPlane, expectedAspects: List<Double>): DocumentDetection? =
        detect(plane, expectedAspects, null)

    /**
     * [detect], also filling [diagnostics] (when given) with the best rectangle
     * scored, passing or not. The result is the same either way: with
     * diagnostics every scored rectangle is measured on all four sides instead
     * of stopping at the first side under the gate, which only costs time.
     */
    @Synchronized
    override fun detect(
        plane: LumaPlane,
        expectedAspects: List<Double>,
        diagnostics: DetectorDiagnostics?,
    ): DocumentDetection? {
        diagnostics?.reset()
        diagnostics?.minConfidence = minConfidence
        diagnostics?.outcome = DetectorDiagnostics.Outcome.TOO_SMALL
        if (plane.width < MIN_SIDE || plane.height < MIN_SIDE) return null
        val factor = (max(plane.width, plane.height) + maxSide - 1) / maxSide
        val w = plane.width / factor
        val h = plane.height / factor
        if (w < MIN_SIDE || h < MIN_SIDE) return null

        reserve(w, h)
        downscale(plane, factor, w, h)
        sobel(w, h)
        project(w, h)
        val columnCount = findPeaks(smoothColumns, w, columnPeaks, columnEdges)
        val rowCount = findPeaks(smoothRows, h, rowPeaks, rowEdges)
        if (diagnostics != null) {
            diagnostics.columnPeaks = columnCount
            diagnostics.rowPeaks = rowCount
            diagnostics.outcome = DetectorDiagnostics.Outcome.TOO_FEW_PEAKS
        }
        if (columnCount < 2 || rowCount < 2) return null
        // Coverages are never negative, so with diagnostics nothing is cut short.
        val cutShort = diagnostics == null

        var bestScore = 0.0
        var candidates = 0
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

                        // A rectangle out of the tie window of the best so far cannot win.
                        val floor = max(minConfidence, bestScore - TIE_WINDOW)
                        val cutoff = if (cutShort) floor else -1.0
                        val leftSide = verticalCoverage(columnPeaks[l], rowPeaks[t], rowPeaks[b], w)
                        var score = leftSide
                        if (score < cutoff) continue
                        val rightSide = verticalCoverage(columnPeaks[r], rowPeaks[t], rowPeaks[b], w)
                        score = min(score, rightSide)
                        if (score < cutoff) continue
                        val topSide = horizontalCoverage(rowPeaks[t], columnPeaks[l], columnPeaks[r], w, h)
                        score = min(score, topSide)
                        if (score < cutoff) continue
                        val bottomSide = horizontalCoverage(rowPeaks[b], columnPeaks[l], columnPeaks[r], w, h)
                        score = min(score, bottomSide)
                        if (diagnostics != null) {
                            diagnostics.shapes++
                            diagnostics.offer(
                                score, leftSide, topSide, rightSide, bottomSide,
                                boxLeft = columnEdges[l] / w,
                                boxTop = rowEdges[t] / h,
                                spanX = width / w,
                                spanY = height / h,
                                aspect = aspect,
                            )
                        }
                        if (score < floor) continue

                        if (score > bestScore) bestScore = score
                        candidateScores[candidates] = score
                        candidateAspects[candidates] = aspect
                        candidateAreas[candidates] = width * height
                        candidateSides[candidates * 4] = l
                        candidateSides[candidates * 4 + 1] = r
                        candidateSides[candidates * 4 + 2] = t
                        candidateSides[candidates * 4 + 3] = b
                        candidates++
                    }
                }
            }
        }
        val chosen = choose(candidates, bestScore, expectedAspects)
        if (diagnostics != null) {
            diagnostics.outcome = when {
                chosen >= 0 -> DetectorDiagnostics.Outcome.FOUND
                diagnostics.shapes == 0 -> DetectorDiagnostics.Outcome.NO_SHAPE
                else -> DetectorDiagnostics.Outcome.BELOW_CONFIDENCE
            }
            if (chosen >= 0) describeChosen(chosen, w, h, diagnostics)
        }
        if (chosen < 0) return null

        val left = columnEdges[candidateSides[chosen * 4]] * factor
        val right = columnEdges[candidateSides[chosen * 4 + 1]] * factor
        val top = rowEdges[candidateSides[chosen * 4 + 2]] * factor
        val bottom = rowEdges[candidateSides[chosen * 4 + 3]] * factor
        return DocumentDetection(
            box = NormRect(
                left = (left / plane.width).coerceIn(0.0, 1.0),
                top = (top / plane.height).coerceIn(0.0, 1.0),
                right = (right / plane.width).coerceIn(0.0, 1.0),
                bottom = (bottom / plane.height).coerceIn(0.0, 1.0),
            ),
            isPortrait = bottom - top > (right - left) * portraitMargin,
            confidence = candidateScores[chosen],
        )
    }

    /** Puts the reported rectangle, [chosen], in [diagnostics], each side measured again. */
    private fun describeChosen(chosen: Int, w: Int, h: Int, diagnostics: DetectorDiagnostics) {
        val l = candidateSides[chosen * 4]
        val r = candidateSides[chosen * 4 + 1]
        val t = candidateSides[chosen * 4 + 2]
        val b = candidateSides[chosen * 4 + 3]
        diagnostics.offer(
            score = candidateScores[chosen],
            left = verticalCoverage(columnPeaks[l], rowPeaks[t], rowPeaks[b], w),
            top = horizontalCoverage(rowPeaks[t], columnPeaks[l], columnPeaks[r], w, h),
            right = verticalCoverage(columnPeaks[r], rowPeaks[t], rowPeaks[b], w),
            bottom = horizontalCoverage(rowPeaks[b], columnPeaks[l], columnPeaks[r], w, h),
            boxLeft = columnEdges[l] / w,
            boxTop = rowEdges[t] / h,
            spanX = (columnEdges[r] - columnEdges[l]) / w,
            spanY = (rowEdges[b] - rowEdges[t]) / h,
            aspect = candidateAspects[chosen],
            force = true,
        )
    }

    /**
     * The candidate to report (step 6), or -1: within [TIE_WINDOW] of [bestScore]
     * and at least [minConfidence], then the aspect closest to [expectedAspects]
     * (within [ASPECT_WINDOW]), then the smallest area.
     */
    private fun choose(candidates: Int, bestScore: Double, expectedAspects: List<Double>): Int {
        val floor = max(minConfidence, bestScore - TIE_WINDOW)
        var closest = Double.POSITIVE_INFINITY
        for (c in 0 until candidates) {
            if (candidateScores[c] < floor) continue
            closest = min(closest, aspectDistance(candidateAspects[c], expectedAspects))
        }
        var chosen = -1
        for (c in 0 until candidates) {
            if (candidateScores[c] < floor) continue
            if (aspectDistance(candidateAspects[c], expectedAspects) > closest + ASPECT_WINDOW) continue
            if (chosen < 0 || candidateAreas[c] < candidateAreas[chosen]) chosen = c
        }
        return chosen
    }

    private fun aspectDistance(aspect: Double, expectedAspects: List<Double>): Double {
        var distance = if (expectedAspects.isEmpty()) 0.0 else Double.POSITIVE_INFINITY
        for (i in expectedAspects.indices) distance = min(distance, abs(aspect - expectedAspects[i]))
        return distance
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

        /** Scores this close to the best are the same quality of rectangle. */
        const val TIE_WINDOW = 0.05

        /** Aspect distances this close to the closest are the same fit. */
        const val ASPECT_WINDOW = 0.05
    }
}
