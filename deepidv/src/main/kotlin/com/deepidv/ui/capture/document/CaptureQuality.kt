package com.deepidv.ui.capture.document

import com.deepidv.classifier.DocumentClassKind
import kotlin.math.max
import kotlin.math.min

/** A point in normalised frame coordinates, where `(0, 0)` is the top-left corner. */
internal data class Offset(val x: Double, val y: Double)

/**
 * One frame's worth of measurements about the document in it.
 *
 * Deliberately just numbers: whatever produced them — a hand-rolled pass over the
 * luma plane, a detection model, a test — the gating logic downstream is the
 * same, and stays testable without any of them.
 */
internal data class CaptureQuality(
    /** Whether a document-shaped object was found at all. */
    val documentDetected: Boolean,
    /** How much of the frame's width the document spans, 0–1. */
    val fillRatio: Double = 0.0,
    /** Long edge over short edge, so always at or above 1. */
    val aspectRatio: Double = 0.0,
    /** Focus estimate; larger is sharper. Unbounded above. */
    val sharpness: Double = 0.0,
    /** Fraction of the document's area blown out by reflections, 0–1. */
    val glareRatio: Double = 0.0,
    /**
     * The document's centre in normalised coordinates.
     *
     * `null` when the producer cannot say, which skips the frame-to-frame jitter
     * check rather than counting an unknown position as movement.
     */
    val center: Offset? = null,
    /**
     * The document's bounding box, normalised with a **top-left** origin (iOS's
     * Vision box is bottom-left). `null` when not measured. Crops the frame sent
     * to the document classifier and feeds its diagnostics.
     */
    val boundingBox: NormRect? = null,
    /** Whether the document's long side runs up and down the frame: a card held sideways. */
    val isPortrait: Boolean = false,
) {
    /** The box's share of the frame, 0–1, or `null` without a box. */
    val boxArea: Double? get() = boundingBox?.area

    /** The box's distance from the nearest frame edge (normalised), or `null`. */
    val edgeMargin: Double?
        get() = boundingBox?.let { minOf(it.left, it.top, 1 - it.right, 1 - it.bottom) }
}

/** A rectangle in normalised frame coordinates, where `(0, 0)` is the top-left corner. */
internal data class NormRect(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width: Double get() = right - left
    val height: Double get() = bottom - top
    val centerX: Double get() = (left + right) / 2
    val centerY: Double get() = (top + bottom) / 2
    val area: Double get() = width * height
}

/**
 * The single piece of guidance to show when a frame is not capturable yet.
 *
 * One value per failing gate, in the order the analyzer checks them, plus the
 * classifier's readings. [CaptureStage.of] turns one into the instruction shown.
 */
internal sealed interface CaptureGuidance {
    /** Nothing document-shaped in view. */
    data object Searching : CaptureGuidance

    /** A card held sideways: its long side runs up and down. */
    data object TurnToLandscape : CaptureGuidance

    /** Found, but too small in frame. */
    data object MoveCloser : CaptureGuidance

    /** Found, but the shape is wrong — cropped, or held at an angle. */
    data object FitDocumentInFrame : CaptureGuidance

    /** Reflections are washing out part of the document. */
    data object ReduceGlare : CaptureGuidance

    /** Framed correctly; waiting for focus and stillness. */
    data object HoldSteady : CaptureGuidance

    /** The document classifier is still checking the card. */
    data object Identifying : CaptureGuidance

    /** Waiting for the document classifier's first answer. */
    data object Connecting : CaptureGuidance

    /** The card looks upside down. */
    data object WrongWay : CaptureGuidance

    /** A health card, which can't be used as ID. */
    data object HealthCard : CaptureGuidance

    /** Another kind of document than the one picked. */
    data class OtherDocument(val kind: DocumentClassKind) : CaptureGuidance
}

/** The analyzer's verdict on a frame. */
internal sealed interface CaptureDecision {
    /** Every gate passed and the frame has been stable long enough. */
    data object Capture : CaptureDecision

    /** Not yet — show [hint]. */
    data class Guide(val hint: CaptureGuidance) : CaptureDecision
}

/**
 * The on-screen cut-out, in normalised coordinates of the surface it was measured in.
 *
 * Shared between the overlay that draws it and the evaluator that measures
 * against it: the gates only make sense relative to the rectangle the person can
 * actually see.
 *
 * [viewAspect] is the width/height of that surface. The preview fills the screen
 * centre-cropped, so a screen whose shape differs from the analysis frame's shows
 * only part of the frame; carrying the surface's shape lets [inFrame] find where
 * the same rectangle sits inside the full frame. `null` means "already in frame
 * coordinates" — the test and preview default.
 */
internal data class GuideRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val viewAspect: Float? = null,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    /**
     * This rectangle re-expressed in the normalised coordinates of a frame that
     * is [frameWidth]×[frameHeight] and shown centre-cropped to fill the view.
     *
     * The frame is scaled until it covers the view in both directions, so the
     * view is a centred window onto it; a point's frame position is its view
     * position offset by the cropped margin and rescaled to the full frame.
     */
    fun inFrame(frameWidth: Int, frameHeight: Int): GuideRect {
        val aspect = viewAspect ?: return this
        if (aspect <= 0f || frameWidth <= 0 || frameHeight <= 0) return this

        val frameAspect = frameWidth.toFloat() / frameHeight.toFloat()
        // Fraction of the frame's width/height that the view actually shows.
        val visibleWidth = if (frameAspect > aspect) aspect / frameAspect else 1f
        val visibleHeight = if (frameAspect > aspect) 1f else frameAspect / aspect
        val marginX = (1f - visibleWidth) / 2f
        val marginY = (1f - visibleHeight) / 2f

        return GuideRect(
            left = marginX + left * visibleWidth,
            top = marginY + top * visibleHeight,
            right = marginX + right * visibleWidth,
            bottom = marginY + bottom * visibleHeight,
            viewAspect = null,
        )
    }
}

/** Aspect ratio of the guide cut-out — an ID-1 card, which passports also fit inside. */
internal const val DOCUMENT_GUIDE_ASPECT: Float = 1.586f

/**
 * The guide rectangle for a container of the given size.
 *
 * Widest it can be inside [inset] on either side, dropping to a height-bound fit
 * on a short container, and centred both ways. Computed rather than stored so the
 * overlay and the evaluator cannot drift apart on rotation.
 */
internal fun documentGuideRect(
    width: Float,
    height: Float,
    inset: Float,
    aspect: Float = DOCUMENT_GUIDE_ASPECT,
): GuideRect {
    if (width <= 0f || height <= 0f || aspect <= 0f) return GuideRect(0f, 0f, 0f, 0f)

    val availableWidth = max(1f, width - inset * 2f)
    val availableHeight = max(1f, height - inset * 2f)
    var guideWidth = availableWidth
    var guideHeight = guideWidth / aspect
    if (guideHeight > availableHeight) {
        guideHeight = availableHeight
        guideWidth = guideHeight * aspect
    }

    val left = (width - guideWidth) / 2f
    val top = (height - guideHeight) / 2f
    return GuideRect(
        left = left / width,
        top = top / height,
        right = min(width, left + guideWidth) / width,
        bottom = min(height, top + guideHeight) / height,
        viewAspect = width / height,
    )
}
