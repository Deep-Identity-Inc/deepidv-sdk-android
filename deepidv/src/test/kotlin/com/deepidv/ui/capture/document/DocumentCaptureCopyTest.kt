package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.R
import com.deepidv.classifier.DocumentClassKind
import com.deepidv.ui.capture.document.DocumentCaptureCopy.Context
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.localization.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// The words on the capture screen. Ports of the copy tests in CaptureStageTests.swift
// and DocumentClassifierScannerTests.swift.
class DocumentCaptureCopyTest {

    private fun res(id: Int, vararg args: Any) = UiText.Res(id, args.toList())

    private val license = DocumentCaptureCopy.noun(DocumentType.DRIVERS_LICENSE)

    // iOS: theWordsFollowTheDocumentAndSide
    @Test
    fun `the words follow the document and side`() {
        val licence = Context(DocumentType.DRIVERS_LICENSE, isFinalSide = false)
        val find = DocumentCaptureCopy.lines(CaptureStage.FindDocument, licence)
        assertEquals(res(R.string.deepidv_fill_the_frame_with_your_fmt, license), find.title)
        assertEquals(DocumentCaptureCopy.automatic, find.subtitle)
        val back = Context(DocumentType.DRIVERS_LICENSE, isBack = true, isFinalSide = true)
        assertEquals(
            res(R.string.deepidv_fill_the_frame_with_the_back_of_your_fmt, license),
            DocumentCaptureCopy.lines(CaptureStage.FindDocument, back).title,
        )
        val passport = Context(DocumentType.PASSPORT)
        assertEquals(
            res(R.string.deepidv_fill_the_frame_with_your_passport_photo_page),
            DocumentCaptureCopy.lines(CaptureStage.FindDocument, passport).title,
        )
        assertEquals(
            res(R.string.deepidv_front_captured),
            DocumentCaptureCopy.lines(CaptureStage.Captured, licence).title,
        )
        assertEquals(
            res(R.string.deepidv_all_done),
            DocumentCaptureCopy.lines(CaptureStage.Captured, back).title,
        )
        assertEquals(
            res(R.string.deepidv_now_show_the_back_of_your_fmt, license),
            DocumentCaptureCopy.lines(CaptureStage.Flip, licence).title,
        )
    }

    // iOS: everyStageHasATitle
    @Test
    fun `every stage has a title`() {
        val stages = listOf(
            CaptureStage.FindDocument, CaptureStage.Adjust(Adjustment.TURN_TO_LANDSCAPE),
            CaptureStage.Adjust(Adjustment.MOVE_CLOSER), CaptureStage.Adjust(Adjustment.FIT_IN_FRAME),
            CaptureStage.Adjust(Adjustment.REDUCE_GLARE), CaptureStage.Checking, CaptureStage.TurnOver,
            CaptureStage.WrongDocument(DocumentClassKind.PASSPORT), CaptureStage.HealthCard,
            CaptureStage.HoldStill, CaptureStage.Captured, CaptureStage.Flip, CaptureStage.Processing,
        )
        for (type in listOf(DocumentType.DRIVERS_LICENSE, DocumentType.ID_CARD, DocumentType.PASSPORT)) {
            for (stage in stages) {
                val title = DocumentCaptureCopy.lines(stage, Context(type)).title
                assertNotNull(title as? UiText.Res, "$stage $type")
            }
        }
        assertEquals(
            res(R.string.deepidv_protected_by_triplelock_encryption_system),
            DocumentCaptureCopy.encryption,
        )
        assertEquals(res(R.string.deepidv_the_photo_will_be_taken_automatically), DocumentCaptureCopy.automatic)
    }

    @Test
    fun `each stage reads as the table says`() {
        val ctx = Context(DocumentType.ID_CARD)
        val noun = DocumentCaptureCopy.noun(DocumentType.ID_CARD)
        fun lines(stage: CaptureStage) = DocumentCaptureCopy.lines(stage, ctx)
        assertEquals(
            CaptureCopy(
                res(R.string.deepidv_turn_your_fmt_sideways, noun),
                res(R.string.deepidv_hold_it_so_its_wider_than_it_is_tall),
            ),
            lines(CaptureStage.Adjust(Adjustment.TURN_TO_LANDSCAPE)),
        )
        assertEquals(
            CaptureCopy(
                res(R.string.deepidv_move_a_little_closer),
                res(R.string.deepidv_your_fmt_should_fill_the_frame, noun),
            ),
            lines(CaptureStage.Adjust(Adjustment.MOVE_CLOSER)),
        )
        assertEquals(
            CaptureCopy(
                res(R.string.deepidv_fit_the_whole_fmt_in_the_frame, noun),
                res(R.string.deepidv_keep_all_four_corners_in_view),
            ),
            lines(CaptureStage.Adjust(Adjustment.FIT_IN_FRAME)),
        )
        assertEquals(
            CaptureCopy(
                res(R.string.deepidv_avoid_the_glare),
                res(R.string.deepidv_tilt_it_slightly_away_from_the_light),
            ),
            lines(CaptureStage.Adjust(Adjustment.REDUCE_GLARE)),
        )
        assertEquals(
            CaptureCopy(
                res(R.string.deepidv_checking_your_fmt, noun),
                res(R.string.deepidv_hold_it_steady_for_a_moment),
            ),
            lines(CaptureStage.Checking),
        )
        assertEquals(
            CaptureCopy(
                res(R.string.deepidv_your_fmt_is_upside_down, noun),
                res(R.string.deepidv_turn_it_the_right_way_up),
            ),
            lines(CaptureStage.TurnOver),
        )
        assertEquals(
            CaptureCopy(
                res(R.string.deepidv_this_looks_like_fmt, CaptureStage.kindLabel(DocumentClassKind.PASSPORT)),
                res(R.string.deepidv_please_use_your_fmt_instead, noun),
            ),
            lines(CaptureStage.WrongDocument(DocumentClassKind.PASSPORT)),
        )
        assertEquals(
            CaptureCopy(
                res(R.string.deepidv_health_cards_cant_be_used),
                res(R.string.deepidv_please_use_a_different_id),
            ),
            lines(CaptureStage.HealthCard),
        )
        assertEquals(
            CaptureCopy(res(R.string.deepidv_hold_still_ellipsis), res(R.string.deepidv_taking_the_photo)),
            lines(CaptureStage.HoldStill),
        )
        assertEquals(
            CaptureCopy(res(R.string.deepidv_all_done), res(R.string.deepidv_your_fmt_was_captured, noun)),
            lines(CaptureStage.Captured),
        )
        assertNull(DocumentCaptureCopy.lines(CaptureStage.Captured, Context(DocumentType.ID_CARD, isFinalSide = false)).subtitle)
        assertEquals(
            CaptureCopy(
                res(R.string.deepidv_now_show_the_back_of_your_fmt, noun),
                res(R.string.deepidv_turn_it_over),
            ),
            lines(CaptureStage.Flip),
        )
        assertEquals(
            CaptureCopy(res(R.string.deepidv_analyzing), res(R.string.deepidv_this_only_takes_a_moment)),
            lines(CaptureStage.Processing),
        )
    }

    @Test
    fun `the noun follows the document type`() {
        assertEquals(res(R.string.deepidv_noun_license), DocumentCaptureCopy.noun(DocumentType.DRIVERS_LICENSE))
        assertEquals(res(R.string.deepidv_noun_idcard), DocumentCaptureCopy.noun(DocumentType.ID_CARD))
        assertEquals(res(R.string.deepidv_noun_passport), DocumentCaptureCopy.noun(DocumentType.PASSPORT))
        assertEquals(res(R.string.deepidv_noun_id), DocumentCaptureCopy.noun(DocumentType.AUTO))
    }

    // iOS: everyClassifierGuidanceHasCopy
    @Test
    fun `every classifier guidance has copy`() {
        assertEquals(res(R.string.deepidv_checking_your_id), CaptureStage.of(CaptureGuidance.Identifying).defaultText)
        assertEquals(
            res(R.string.deepidv_your_card_is_upside_down_turn_it_the_right_way_up),
            CaptureStage.of(CaptureGuidance.WrongWay).defaultText,
        )
        assertEquals(
            res(R.string.deepidv_health_cards_cant_be_used_please_use_a_different_id),
            CaptureStage.of(CaptureGuidance.HealthCard).defaultText,
        )
        assertEquals(
            res(
                R.string.deepidv_this_looks_like_fmt_is_this_the_right_document,
                res(R.string.deepidv_an_id_card),
            ),
            CaptureStage.of(CaptureGuidance.OtherDocument(DocumentClassKind.ID_CARD)).defaultText,
        )
        assertEquals(
            CaptureStage.of(CaptureGuidance.Identifying).defaultText,
            CaptureStage.of(CaptureGuidance.Connecting).defaultText,
        )
    }
}
