package com.deepidv.ui.capture.selfie

/**
 * Decides whether a measured frame holds a usable selfie.
 *
 * The document analyzer without the drift check: a face has no fixed outline to
 * track a centre against frame to frame, so stillness is left entirely to the
 * consecutive-frame count.
 */
internal class SelfieCaptureAnalyzer(
    private val tunables: SelfieCaptureTunables = SelfieCaptureTunables(),
) {

    private var streak = 0

    /** The first gate [quality] fails, or `null` when it passes all of them. */
    fun assess(quality: FaceQuality): SelfieGuidance? = when {
        quality.faceCount == 0 -> SelfieGuidance.NO_FACE
        quality.faceCount > 1 -> SelfieGuidance.MULTIPLE_FACES
        quality.faceWidthRatio < tunables.minFaceWidthRatio -> SelfieGuidance.MOVE_CLOSER
        quality.centerOffset > tunables.maxCenterOffset -> SelfieGuidance.CENTER_FACE
        else -> null
    }

    /** Folds [assess] together with the consecutive-frame count. */
    fun evaluate(quality: FaceQuality): SelfieCaptureDecision {
        val hint = assess(quality)
        if (hint != null) {
            streak = 0
            return SelfieCaptureDecision.Guide(hint)
        }

        streak++
        return if (streak >= tunables.stabilityFrameCount) {
            SelfieCaptureDecision.Capture
        } else {
            SelfieCaptureDecision.Guide(SelfieGuidance.HOLD_STEADY)
        }
    }

    /** Forgets the streak so far. */
    fun reset() {
        streak = 0
    }
}
