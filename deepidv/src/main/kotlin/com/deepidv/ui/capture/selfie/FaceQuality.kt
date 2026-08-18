package com.deepidv.ui.capture.selfie

/**
 * One frame's worth of measurements about the face in it.
 *
 * [centerOffset] defaults to 1.0 rather than 0.0 so a default-constructed
 * reading — the "nothing found" case — reads as badly off-centre instead of as
 * perfectly framed.
 */
internal data class FaceQuality(
    /** How many faces were found. */
    val faceCount: Int,
    /** How much of the frame's width the face spans, 0–1. */
    val faceWidthRatio: Double = 0.0,
    /** Distance from the face's centre to the frame's, in normalised units. */
    val centerOffset: Double = 1.0,
)

/** What to tell the person, when the frame is not usable yet. */
internal enum class SelfieGuidance {
    /** No face in view. */
    NO_FACE,

    /** More than one face in view. */
    MULTIPLE_FACES,

    /** Found, but too small in frame. */
    MOVE_CLOSER,

    /** Found and large enough, but off to one side. */
    CENTER_FACE,

    /** Framed correctly; waiting for stillness. */
    HOLD_STEADY,
}

/** The analyzer's verdict on a frame. */
internal sealed interface SelfieCaptureDecision {
    /** Every gate passed, for long enough in a row. */
    data object Capture : SelfieCaptureDecision

    /** Not yet — show [hint]. */
    data class Guide(val hint: SelfieGuidance) : SelfieCaptureDecision
}
