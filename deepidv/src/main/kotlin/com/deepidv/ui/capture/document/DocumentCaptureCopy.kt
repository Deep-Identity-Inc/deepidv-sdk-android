package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.R
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.localization.UiText

/**
 * The words on the document capture screen: a title and a subtitle for each stage,
 * worded for the document and side being captured. iOS `CaptureCopy`.
 */
internal object DocumentCaptureCopy {
    /** What the screen is capturing, for the wording. */
    data class Context(
        val documentType: DocumentType,
        val isBack: Boolean = false,
        val isFinalSide: Boolean = true,
    )

    /** The fixed line under the frame. */
    val encryption: UiText = UiText.Res(R.string.deepidv_protected_by_triplelock_encryption_system)

    /** The subtitle while the camera waits for a good frame. */
    val automatic: UiText = UiText.Res(R.string.deepidv_the_photo_will_be_taken_automatically)

    /** The title and subtitle for [stage]. */
    fun lines(stage: CaptureStage, context: Context): CaptureCopy {
        val noun = noun(context.documentType)
        return when (stage) {
            CaptureStage.FindDocument -> when {
                context.isBack -> CaptureCopy(res(R.string.deepidv_fill_the_frame_with_the_back_of_your_fmt, noun), automatic)
                context.documentType == DocumentType.PASSPORT ->
                    CaptureCopy(res(R.string.deepidv_fill_the_frame_with_your_passport_photo_page), automatic)
                else -> CaptureCopy(res(R.string.deepidv_fill_the_frame_with_your_fmt, noun), automatic)
            }
            is CaptureStage.Adjust -> when (stage.adjustment) {
                Adjustment.TURN_TO_LANDSCAPE -> CaptureCopy(
                    res(R.string.deepidv_turn_your_fmt_sideways, noun),
                    res(R.string.deepidv_hold_it_so_its_wider_than_it_is_tall),
                )
                Adjustment.MOVE_CLOSER -> CaptureCopy(
                    res(R.string.deepidv_move_a_little_closer),
                    res(R.string.deepidv_your_fmt_should_fill_the_frame, noun),
                )
                Adjustment.FIT_IN_FRAME -> CaptureCopy(
                    res(R.string.deepidv_fit_the_whole_fmt_in_the_frame, noun),
                    res(R.string.deepidv_keep_all_four_corners_in_view),
                )
                Adjustment.REDUCE_GLARE -> CaptureCopy(
                    res(R.string.deepidv_avoid_the_glare),
                    res(R.string.deepidv_tilt_it_slightly_away_from_the_light),
                )
            }
            CaptureStage.Checking -> CaptureCopy(
                res(R.string.deepidv_checking_your_fmt, noun),
                res(R.string.deepidv_hold_it_steady_for_a_moment),
            )
            CaptureStage.TurnOver -> CaptureCopy(
                res(R.string.deepidv_your_fmt_is_upside_down, noun),
                res(R.string.deepidv_turn_it_the_right_way_up),
            )
            is CaptureStage.WrongDocument -> CaptureCopy(
                res(R.string.deepidv_this_looks_like_fmt, CaptureStage.kindLabel(stage.kind)),
                res(R.string.deepidv_please_use_your_fmt_instead, noun),
            )
            CaptureStage.HealthCard -> CaptureCopy(
                res(R.string.deepidv_health_cards_cant_be_used),
                res(R.string.deepidv_please_use_a_different_id),
            )
            CaptureStage.HoldStill -> CaptureCopy(
                res(R.string.deepidv_hold_still_ellipsis),
                res(R.string.deepidv_taking_the_photo),
            )
            CaptureStage.Captured ->
                if (context.isFinalSide) {
                    CaptureCopy(res(R.string.deepidv_all_done), res(R.string.deepidv_your_fmt_was_captured, noun))
                } else {
                    CaptureCopy(res(R.string.deepidv_front_captured), null)
                }
            CaptureStage.Flip -> CaptureCopy(
                res(R.string.deepidv_now_show_the_back_of_your_fmt, noun),
                res(R.string.deepidv_turn_it_over),
            )
            CaptureStage.Processing -> CaptureCopy(
                res(R.string.deepidv_analyzing),
                res(R.string.deepidv_this_only_takes_a_moment),
            )
        }
    }

    /**
     * The document in a sentence: "license", "ID card", "passport". Keyed apart from
     * the picker's titles, which some languages capitalize.
     */
    fun noun(type: DocumentType): UiText = UiText.Res(
        when (type) {
            DocumentType.DRIVERS_LICENSE -> R.string.deepidv_noun_license
            DocumentType.ID_CARD -> R.string.deepidv_noun_idcard
            DocumentType.PASSPORT -> R.string.deepidv_noun_passport
            DocumentType.AUTO -> R.string.deepidv_noun_id
        },
    )

    private fun res(id: Int, vararg args: Any): UiText = UiText.Res(id, args.toList())
}
