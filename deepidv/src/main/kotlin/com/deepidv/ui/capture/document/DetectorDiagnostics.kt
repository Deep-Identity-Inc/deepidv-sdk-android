package com.deepidv.ui.capture.document

import java.util.Locale

/**
 * What [GradientProjectionDetector] saw in one frame, for the debug log only:
 * the best rectangle it scored even when that one fails the gate, or why there
 * was none to score.
 *
 * Filled only when passed to [DocumentDetector.detect]; a detector run without
 * it does the same work as before and fills nothing. Reused frame to frame
 * ([reset]), so recording allocates nothing; only [describe] builds a string.
 * Geometry and coverages only: nothing read off the card.
 */
internal class DetectorDiagnostics {

    /** How far the search got. */
    enum class Outcome(val reason: String) {
        NOT_RUN("not measured"),
        TOO_SMALL("frame too small"),
        TOO_FEW_PEAKS("fewer than two edge peaks across or down"),
        NO_SHAPE("no peak pair met span/aspect"),
        BELOW_CONFIDENCE("best below minConfidence"),
        FOUND("found"),
    }

    var outcome: Outcome = Outcome.NOT_RUN

    /** The gate the score was held to. */
    var minConfidence: Double = 0.0

    /** Edge peaks found across the columns and down the rows. */
    var columnPeaks: Int = 0
    var rowPeaks: Int = 0

    /** Rectangles the peaks made that met the span and aspect filters, so were scored. */
    var shapes: Int = 0

    /**
     * Whether a rectangle is described below: the one reported when [passed],
     * otherwise the best-scoring one that was scored.
     */
    var hasCandidate: Boolean = false

    /** The weakest side's coverage. */
    var score: Double = 0.0
    var leftCoverage: Double = 0.0
    var topCoverage: Double = 0.0
    var rightCoverage: Double = 0.0
    var bottomCoverage: Double = 0.0

    /** The rectangle's left and top edge, and its width and height, as shares of the frame. */
    var left: Double = 0.0
    var top: Double = 0.0
    var spanX: Double = 0.0
    var spanY: Double = 0.0

    /** Long side over short side, in pixels. */
    var aspect: Double = 0.0

    /** Whether the detector returned a document. */
    val passed: Boolean get() = outcome == Outcome.FOUND

    fun reset() {
        outcome = Outcome.NOT_RUN
        minConfidence = 0.0
        columnPeaks = 0
        rowPeaks = 0
        shapes = 0
        hasCandidate = false
    }

    /** Records a scored rectangle when it beats the best so far (or [force]s it: the one reported). */
    fun offer(
        score: Double,
        left: Double,
        top: Double,
        right: Double,
        bottom: Double,
        boxLeft: Double,
        boxTop: Double,
        spanX: Double,
        spanY: Double,
        aspect: Double,
        force: Boolean = false,
    ) {
        if (!force && hasCandidate && score <= this.score) return
        hasCandidate = true
        this.score = score
        leftCoverage = left
        topCoverage = top
        rightCoverage = right
        bottomCoverage = bottom
        this.left = boxLeft
        this.top = boxTop
        this.spanX = spanX
        this.spanY = spanY
        this.aspect = aspect
    }

    /**
     * One line: `det=pass score=0.91 cov[L=0.95 T=0.91 R=0.97 B=0.93] at=0.19,0.30
     * span=0.62x0.41 aspect=1.58 peaks=6x6 shapes=12`, with `det=FAIL(<reason>)`
     * or `det=none(<reason>)` when nothing passed.
     */
    fun describe(): String = buildString {
        append("det=")
        when {
            passed -> append("pass")
            hasCandidate -> append("FAIL(").append(outcome.reason).append(' ').append(f2(minConfidence)).append(')')
            else -> append("none(").append(outcome.reason).append(')')
        }
        if (hasCandidate) {
            append(" score=").append(f2(score))
            append(" cov[L=").append(f2(leftCoverage))
            append(" T=").append(f2(topCoverage))
            append(" R=").append(f2(rightCoverage))
            append(" B=").append(f2(bottomCoverage)).append(']')
            append(" at=").append(f2(left)).append(',').append(f2(top))
            append(" span=").append(f2(spanX)).append('x').append(f2(spanY))
            append(" aspect=").append(f2(aspect))
        }
        if (outcome != Outcome.NOT_RUN && outcome != Outcome.TOO_SMALL) {
            append(" peaks=").append(columnPeaks).append('x').append(rowPeaks)
            append(" shapes=").append(shapes)
        }
    }

    internal companion object {
        fun f2(value: Double): String = String.format(Locale.ROOT, "%.2f", value)
    }
}
