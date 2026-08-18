package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import kotlin.math.abs
import kotlin.math.hypot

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

    private var streak = 0
    private var previousCenter: Offset? = null

    /**
     * A passport page is nearly square-ish at 1.42; cards and licences are the
     * ID-1 ratio. With no declared type, either shape is acceptable.
     */
    private val aspectTargets: List<Double> = when (documentType) {
        DocumentType.PASSPORT -> listOf(PASSPORT_ASPECT)
        DocumentType.ID_CARD, DocumentType.DRIVERS_LICENSE -> listOf(CARD_ASPECT)
        DocumentType.AUTO -> listOf(PASSPORT_ASPECT, CARD_ASPECT)
    }

    /** The first gate [quality] fails, or `null` when it passes all of them. */
    fun assess(quality: CaptureQuality): CaptureGuidance? = when {
        !quality.documentDetected -> CaptureGuidance.SEARCHING
        quality.fillRatio < tunables.minFillRatio -> CaptureGuidance.MOVE_CLOSER
        !aspectMatches(quality.aspectRatio) -> CaptureGuidance.FIT_DOCUMENT_IN_FRAME
        quality.glareRatio > tunables.maxGlareRatio -> CaptureGuidance.REDUCE_GLARE
        quality.sharpness < tunables.minSharpness -> CaptureGuidance.HOLD_STEADY
        else -> null
    }

    /**
     * Folds [assess] together with the stability count and the drift check.
     *
     * Movement is judged on the centre rather than the gates, because a document
     * being slid across a desk passes every one of them on every frame.
     */
    fun evaluate(quality: CaptureQuality): CaptureDecision {
        val hint = assess(quality)
        val previous = previousCenter
        previousCenter = quality.center

        if (hint != null) {
            streak = 0
            return CaptureDecision.Guide(hint)
        }

        val current = quality.center
        if (previous != null && current != null && drift(previous, current) > tunables.maxCenterJitter) {
            streak = 0
            return CaptureDecision.Guide(CaptureGuidance.HOLD_STEADY)
        }

        streak++
        return if (streak >= tunables.stabilityFrameCount) {
            CaptureDecision.Capture
        } else {
            CaptureDecision.Guide(CaptureGuidance.HOLD_STEADY)
        }
    }

    /**
     * Forgets everything learned so far.
     *
     * Called at the flip: the back of a document is a different scene, and frames
     * counted against the front must not carry over into it.
     */
    fun reset() {
        streak = 0
        previousCenter = null
    }

    private fun aspectMatches(aspect: Double): Boolean =
        aspectTargets.any { abs(aspect - it) <= tunables.aspectTolerance }

    private fun drift(from: Offset, to: Offset): Double = hypot(to.x - from.x, to.y - from.y)

    private companion object {
        const val PASSPORT_ASPECT = 1.42
        const val CARD_ASPECT = 1.586
    }
}
