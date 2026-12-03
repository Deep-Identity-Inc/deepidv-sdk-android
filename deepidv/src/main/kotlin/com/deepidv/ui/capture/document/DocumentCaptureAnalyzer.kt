package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Decides whether a measured frame is worth capturing.
 *
 * Pure and stateful in one small way — it counts how many good frames have
 * arrived in a row — which is what stops a single lucky frame from firing the
 * shutter mid-movement.
 *
 * Gate order is deliberate: each check assumes the ones before it passed, so
 * complaining about glare on a document that is not in frame yet never happens.
 */
internal class DocumentCaptureAnalyzer(
    private val documentType: DocumentType,
    private val tunables: DocumentCaptureTunables = DocumentCaptureTunables(),
) {

    /**
     * The fill the on-screen frame asks for, as a share of the camera frame's
     * width, when it is less than [DocumentCaptureTunables.minFillRatio]: a card
     * that fills the drawn frame is close enough, however large the frame is
     * drawn. `0` (or less) means no frame is known.
     */
    var guideFill: Double = 0.0

    /**
     * Whether the camera frames are turned from the screen: landscape frames
     * under a portrait screen, or the reverse. A card's shape in such a frame
     * says nothing about how it is held on screen, so it is never asked to turn.
     */
    var framesTurnedFromScreen: Boolean = false

    /** Consecutive fully-passing frames so far; zero whenever a gate fails. */
    var consecutiveGoodFrames: Int = 0
        private set

    private var previousCenter: Offset? = null

    /** Whether the previous frame was measured on the classifier's box. */
    private var previousOnServerBox = false

    /**
     * How far the centre moved since the previous frame, as last measured by
     * [evaluate]; NaN when it was not (a gate failed, or a centre is unknown).
     * For the debug log.
     */
    var lastCenterShift: Double = Double.NaN
        private set

    /** The fill a frame needs to count as close enough. */
    val minFill: Double
        get() = if (guideFill > 0) minOf(tunables.minFillRatio, guideFill) else tunables.minFillRatio

    /**
     * The first gate [quality] fails, or `null` when it passes all of them.
     *
     * `checksSharpness = false` leaves out the blur gate: with the classifier in
     * play blur never holds a frame back, because the score is not comparable
     * across cameras and the photo is the sharpest frame kept.
     */
    fun assess(quality: CaptureQuality, checksSharpness: Boolean = true): CaptureGuidance? = when {
        !quality.documentDetected -> CaptureGuidance.Searching
        // Before distance: a sideways card is narrow, so it reads as too far away.
        isSideways(quality) -> CaptureGuidance.TurnToLandscape
        quality.fillRatio < minFill -> CaptureGuidance.MoveCloser
        !aspectMatches(quality.aspectRatio) -> CaptureGuidance.FitDocumentInFrame
        quality.glareRatio > tunables.maxGlareRatio -> CaptureGuidance.ReduceGlare
        checksSharpness && quality.sharpness < tunables.minSharpness -> CaptureGuidance.HoldSteady
        else -> null
    }

    /**
     * Whether the document is in position: seen, the right way round, close
     * enough, the right shape and free of glare. Sharpness and steadiness are
     * left out: the classifier reads a card that is a little soft or still
     * moving, and the capture hold checks both. This is what lets a classifier
     * answer vote.
     */
    fun isFramed(quality: CaptureQuality): Boolean =
        quality.documentDetected && !isSideways(quality) &&
            quality.fillRatio >= minFill &&
            aspectMatches(quality.aspectRatio) && quality.glareRatio <= tunables.maxGlareRatio

    /**
     * Folds [assess] together with the stability count and the drift check.
     *
     * Movement is judged on the centre rather than the gates, because a document
     * being slid across a desk passes every one of them on every frame. A `null`
     * centre skips the drift check, and so does a frame measured on the
     * classifier's box, or the first after one: the box only moves when an
     * answer lands, and its steadiness is judged across answers
     * ([com.deepidv.ui.capture.document.classifier.ServerBoxes.read]).
     */
    fun evaluate(quality: CaptureQuality, checksSharpness: Boolean = true): CaptureDecision {
        lastCenterShift = Double.NaN
        val failure = assess(quality, checksSharpness)
        val serverPath = quality.measuredOnServerBox || previousOnServerBox
        previousOnServerBox = quality.measuredOnServerBox
        if (failure != null) {
            consecutiveGoodFrames = 0
            previousCenter = quality.center
            return CaptureDecision.Guide(failure)
        }
        val previous = previousCenter
        val current = quality.center
        if (previous != null && current != null) lastCenterShift = distance(previous, current)
        if (!serverPath && previous != null && current != null && lastCenterShift > tunables.maxCenterJitter) {
            consecutiveGoodFrames = 0
            previousCenter = current
            return CaptureDecision.Guide(CaptureGuidance.HoldSteady)
        }
        previousCenter = current
        consecutiveGoodFrames++
        return if (consecutiveGoodFrames >= tunables.stabilityFrameCount) {
            CaptureDecision.Capture
        } else {
            CaptureDecision.Guide(CaptureGuidance.HoldSteady)
        }
    }

    /**
     * Forgets everything learned so far.
     *
     * Called at the flip: the back of a document is a different scene, and frames
     * counted against the front must not carry over into it.
     */
    fun reset() {
        consecutiveGoodFrames = 0
        previousCenter = null
        previousOnServerBox = false
        lastCenterShift = Double.NaN
    }

    /**
     * A card held with its long side up and down. Not for a passport: the open
     * booklet is often taller than it is wide, and only its page is read.
     */
    private fun isSideways(quality: CaptureQuality): Boolean =
        quality.isPortrait && documentType != DocumentType.PASSPORT && !framesTurnedFromScreen

    /** Whether [aspect] is within tolerance of one of the picked type's shapes. */
    fun aspectMatches(aspect: Double): Boolean =
        aspectTargets(documentType).any { abs(aspect - it) <= tunables.aspectTolerance }

    companion object {
        /** The shape measured around an open passport booklet, about its photo page. */
        const val OPEN_BOOKLET = 1.15
        private const val PASSPORT_ASPECT = 1.42
        private const val CARD_ASPECT = 1.586

        /**
         * The fill that covers [share] of a frame drawn [widthShare] of the screen
         * wide, as a share of a camera frame [frameAspect] (width ÷ height) wide,
         * under a preview that fills a screen [screenAspect] wide.
         */
        fun guideFill(widthShare: Double, screenAspect: Double, frameAspect: Double, share: Double): Double {
            // Aspect-fill crops the camera frame's width when the screen is narrower.
            // Written as Swift's min(1, x) (`x < 1 ? x : 1`), so a NaN ratio sees it all.
            val ratio = screenAspect / frameAspect
            val visible = if (frameAspect > 0) (if (ratio < 1.0) ratio else 1.0) else 1.0
            return widthShare * visible * share
        }

        /**
         * Target long/short aspect ratios per type. A passport is its data page
         * (ID-3, ≈ 1.42) or the open booklet around it ([OPEN_BOOKLET]); cards and
         * licences are ID-1 (≈ 1.586); with no declared type, any of them.
         */
        fun aspectTargets(type: DocumentType): List<Double> = when (type) {
            DocumentType.PASSPORT -> listOf(OPEN_BOOKLET, PASSPORT_ASPECT)
            DocumentType.ID_CARD, DocumentType.DRIVERS_LICENSE -> listOf(CARD_ASPECT)
            DocumentType.AUTO -> listOf(OPEN_BOOKLET, PASSPORT_ASPECT, CARD_ASPECT)
        }

        /** Euclidean distance between two normalised points, as iOS computes it. */
        private fun distance(a: Offset, b: Offset): Double {
            val dx = a.x - b.x
            val dy = a.y - b.y
            return sqrt(dx * dx + dy * dy)
        }
    }
}
