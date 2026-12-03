package com.deepidv.ui.capture.document

import com.deepidv.R
import com.deepidv.classifier.DocumentClassKind
import com.deepidv.ui.localization.UiText

/** What to change about a document in view. */
internal enum class Adjustment { TURN_TO_LANDSCAPE, MOVE_CLOSER, FIT_IN_FRAME, REDUCE_GLARE }

/**
 * What the capture screen asks of the user right now: one instruction at a time.
 *
 * The capture model works out a stage from its state on every frame, and
 * [CaptureStagePresenter] decides when the screen moves to it, so a hint that is
 * true for one frame and false the next never flashes on screen.
 */
internal sealed interface CaptureStage {
    /** No document in view yet. */
    data object FindDocument : CaptureStage

    /** A document is in view but needs adjusting before it can be read. */
    data class Adjust(val adjustment: Adjustment) : CaptureStage

    /** The document classifier is checking the document. */
    data object Checking : CaptureStage

    /** The card is upside down. */
    data object TurnOver : CaptureStage

    /** Another kind of document than the one picked. */
    data class WrongDocument(val kind: DocumentClassKind) : CaptureStage

    /** A health card, which can't be used. */
    data object HealthCard : CaptureStage

    /** In position: hold still while the capture completes. */
    data object HoldStill : CaptureStage

    /** A side was just captured. */
    data object Captured : CaptureStage

    /** The front is captured: turn the card over for the back. */
    data object Flip : CaptureStage

    /** The photos are being sent. */
    data object Processing : CaptureStage

    /**
     * Stages the screen moves to at once. They follow from something that
     * happened (a photo was taken, a side is done), not from a single frame.
     */
    val isImmediate: Boolean
        get() = this == Captured || this == Flip || this == Processing

    /**
     * The least time, in seconds, the stage stays on screen once shown, so the
     * flip animation plays through even when the card is turned at once.
     */
    val minimumShow: Double
        get() = if (this == Flip) 1.6 else 0.0

    /** Stages that tell the user something is wrong, for a warning haptic. */
    val isProblem: Boolean
        get() = this is WrongDocument || this == HealthCard

    /**
     * The default instruction, or `null` for a stage the screen shows without
     * one (the captured tick, the processing screen).
     */
    val defaultText: UiText?
        get() = when (this) {
            FindDocument -> UiText.Res(R.string.deepidv_point_the_camera_at_your_document)
            is Adjust -> when (adjustment) {
                Adjustment.TURN_TO_LANDSCAPE -> UiText.Res(R.string.deepidv_turn_your_card_to_landscape)
                Adjustment.MOVE_CLOSER -> UiText.Res(R.string.deepidv_move_closer)
                Adjustment.FIT_IN_FRAME -> UiText.Res(R.string.deepidv_fit_your_document_in_the_frame)
                Adjustment.REDUCE_GLARE ->
                    UiText.Res(R.string.deepidv_tilt_it_away_from_the_light_to_reduce_glare)
            }
            Checking -> UiText.Res(R.string.deepidv_checking_your_id)
            TurnOver -> UiText.Res(R.string.deepidv_your_card_is_upside_down_turn_it_the_right_way_up)
            is WrongDocument -> UiText.Res(
                R.string.deepidv_this_looks_like_fmt_is_this_the_right_document,
                listOf(kindLabel(kind)),
            )
            HealthCard -> UiText.Res(R.string.deepidv_health_cards_cant_be_used_please_use_a_different_id)
            HoldStill -> UiText.Res(R.string.deepidv_hold_still)
            Captured, Processing -> null
            Flip -> UiText.Res(R.string.deepidv_now_turn_it_over_to_scan_the_back)
        }

    companion object {
        /** The stage for a live guidance hint. */
        fun of(guidance: CaptureGuidance): CaptureStage = when (guidance) {
            CaptureGuidance.Searching -> FindDocument
            CaptureGuidance.TurnToLandscape -> Adjust(Adjustment.TURN_TO_LANDSCAPE)
            CaptureGuidance.MoveCloser -> Adjust(Adjustment.MOVE_CLOSER)
            CaptureGuidance.FitDocumentInFrame -> Adjust(Adjustment.FIT_IN_FRAME)
            CaptureGuidance.ReduceGlare -> Adjust(Adjustment.REDUCE_GLARE)
            CaptureGuidance.HoldSteady -> HoldStill
            CaptureGuidance.Identifying, CaptureGuidance.Connecting -> Checking
            CaptureGuidance.WrongWay -> TurnOver
            CaptureGuidance.HealthCard -> HealthCard
            is CaptureGuidance.OtherDocument -> WrongDocument(guidance.kind)
        }

        /** A document kind in a sentence: "a driver's license", "an ID card". */
        fun kindLabel(kind: DocumentClassKind): UiText = when (kind) {
            DocumentClassKind.DRIVERS_LICENCE -> UiText.Res(R.string.deepidv_a_drivers_license)
            DocumentClassKind.ID_CARD -> UiText.Res(R.string.deepidv_an_id_card)
            DocumentClassKind.HEALTH_CARD -> UiText.Res(R.string.deepidv_a_health_card)
            DocumentClassKind.FEDERAL -> UiText.Res(R.string.deepidv_a_government_id)
            DocumentClassKind.PASSPORT -> UiText.Res(R.string.deepidv_a_passport)
        }
    }
}

/**
 * Decides which stage is on screen. A new stage replaces the one shown only once
 * it has held for [SETTLE], so a frame or two of a different reading never
 * flashes a different instruction. Stages that follow from an event
 * ([CaptureStage.isImmediate]) show at once.
 *
 * Pure and clock-free: the caller passes `now`, in seconds.
 */
internal class CaptureStagePresenter(initial: CaptureStage = CaptureStage.FindDocument) {

    /** The stage on screen. */
    var shown: CaptureStage = initial
        private set

    private var shownSince: Double? = null
    private var candidate: CaptureStage? = null
    private var candidateSince: Double = 0.0

    /** Offers the stage the capture is in at [now]; returns the stage to show. */
    fun update(next: CaptureStage, now: Double): CaptureStage {
        val since = shownSince ?: now
        shownSince = since
        if (next == shown) {
            candidate = null
        } else if (next.isImmediate) {
            show(next, now)
        } else {
            if (candidate != next) {
                candidate = next
                candidateSince = now
            }
            val held = now - candidateSince >= SETTLE - 1e-9
            val shownLongEnough = now - since >= shown.minimumShow - 1e-9
            if (held && shownLongEnough) show(next, now)
        }
        return shown
    }

    private fun show(stage: CaptureStage, now: Double) {
        shown = stage
        shownSince = now
        candidate = null
    }

    companion object {
        /** How long, in seconds, a new stage must hold before it replaces the one on screen. */
        const val SETTLE: Double = 0.5
    }
}
