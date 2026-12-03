package com.deepidv.ui.capture.document

import com.deepidv.R
import com.deepidv.classifier.DocumentClassKind
import com.deepidv.ui.localization.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// The one instruction on the capture screen, and when it changes. Ports of
// CaptureStageTests.swift (stage and presenter); the layout ports live in
// DocumentWindowLayoutTest and the copy ports in Task 10.
class CaptureStageTest {

    private val settle = CaptureStagePresenter.SETTLE

    // iOS: everyGuidanceHasOneStageWithText
    @Test
    fun `every guidance has one stage with text`() {
        val all: List<CaptureGuidance> = listOf(
            CaptureGuidance.Searching, CaptureGuidance.TurnToLandscape, CaptureGuidance.MoveCloser,
            CaptureGuidance.FitDocumentInFrame, CaptureGuidance.ReduceGlare,
            CaptureGuidance.HoldSteady, CaptureGuidance.Identifying, CaptureGuidance.Connecting,
            CaptureGuidance.WrongWay, CaptureGuidance.HealthCard,
            CaptureGuidance.OtherDocument(DocumentClassKind.PASSPORT),
        )
        for (guidance in all) {
            assertNotNull(CaptureStage.of(guidance).defaultText, "$guidance")
        }
        assertEquals(CaptureStage.of(CaptureGuidance.Connecting), CaptureStage.of(CaptureGuidance.Identifying))
        assertEquals(
            CaptureStage.WrongDocument(DocumentClassKind.DRIVERS_LICENCE),
            CaptureStage.of(CaptureGuidance.OtherDocument(DocumentClassKind.DRIVERS_LICENCE)),
        )
    }

    // iOS: aNewStageShowsOnlyOnceItHasHeld
    @Test
    fun `a new stage shows only once it has held`() {
        assertEquals(0.5, settle)
        val presenter = CaptureStagePresenter()
        val moveCloser = CaptureStage.Adjust(Adjustment.MOVE_CLOSER)
        assertEquals(CaptureStage.FindDocument, presenter.update(moveCloser, now = 0.0))
        assertEquals(CaptureStage.FindDocument, presenter.update(moveCloser, now = 0.49))
        assertEquals(moveCloser, presenter.update(moveCloser, now = 0.5))
    }

    // iOS: aReadingThatChangesFrameToFrameNeverFlashes
    @Test
    fun `a reading that changes frame to frame never flashes`() {
        // A passport held up for a licence: the readings jump around every frame.
        val readings: List<CaptureStage> = listOf(
            CaptureStage.Checking, CaptureStage.TurnOver, CaptureStage.HoldStill,
            CaptureStage.WrongDocument(DocumentClassKind.DRIVERS_LICENCE),
            CaptureStage.Adjust(Adjustment.MOVE_CLOSER),
        )
        val presenter = CaptureStagePresenter(CaptureStage.Checking)
        val shown = mutableSetOf<CaptureStage>()
        for (i in 0 until 60) {
            val now = i.toDouble() / 30
            shown += presenter.update(readings[i % readings.size], now)
        }
        assertEquals(setOf<CaptureStage>(CaptureStage.Checking), shown)
    }

    // iOS: aBriefOtherReadingDoesNotResetTheShownStage
    @Test
    fun `a brief other reading does not reset the shown stage`() {
        val presenter = CaptureStagePresenter(CaptureStage.HoldStill)
        presenter.update(CaptureStage.Checking, now = 0.0)
        presenter.update(CaptureStage.HoldStill, now = 0.2)
        // The checking reading started again: it has to hold afresh.
        presenter.update(CaptureStage.Checking, now = 0.3)
        assertEquals(CaptureStage.HoldStill, presenter.update(CaptureStage.Checking, now = 0.7))
        assertEquals(CaptureStage.Checking, presenter.update(CaptureStage.Checking, now = 0.8))
    }

    // iOS: whatFollowsAnEventShowsAtOnce
    @Test
    fun `what follows an event shows at once`() {
        for (stage in listOf(CaptureStage.Captured, CaptureStage.Flip, CaptureStage.Processing)) {
            val presenter = CaptureStagePresenter(CaptureStage.HoldStill)
            assertEquals(stage, presenter.update(stage, now = 0.0), "$stage")
        }
    }

    // iOS: onlyTheWrongDocumentStagesAreProblems
    @Test
    fun `only the wrong document stages are problems`() {
        assertTrue(CaptureStage.WrongDocument(DocumentClassKind.PASSPORT).isProblem)
        assertTrue(CaptureStage.HealthCard.isProblem)
        assertFalse(CaptureStage.TurnOver.isProblem)
        assertFalse(CaptureStage.Adjust(Adjustment.MOVE_CLOSER).isProblem)
    }

    // iOS: theCapturedTickAndTheProcessingScreenHaveNoInstruction
    @Test
    fun `the captured tick and the processing screen have no instruction`() {
        assertNull(CaptureStage.Captured.defaultText)
        assertNull(CaptureStage.Processing.defaultText)
        assertEquals(
            UiText.Res(R.string.deepidv_now_turn_it_over_to_scan_the_back),
            CaptureStage.Flip.defaultText,
        )
    }

    // iOS: theFlipStaysUpLongEnoughToSeeItTurn
    @Test
    fun `the flip stays up long enough to see it turn`() {
        val presenter = CaptureStagePresenter(CaptureStage.Captured)
        assertEquals(CaptureStage.Flip, presenter.update(CaptureStage.Flip, now = 10.0))
        // The card left the frame at once and the back is in view: still the flip.
        presenter.update(CaptureStage.FindDocument, now = 10.1)
        assertEquals(CaptureStage.Flip, presenter.update(CaptureStage.FindDocument, now = 11.5))
        assertEquals(CaptureStage.FindDocument, presenter.update(CaptureStage.FindDocument, now = 11.6))
    }

    @Test
    fun `tunables match iOS`() {
        val t = DocumentCaptureTunables()
        assertEquals(0.55, t.minFillRatio)
        assertEquals(0.75, t.guideFillShare)
        assertEquals(0.22, t.aspectTolerance)
        assertEquals(150.0, t.minSharpness)
        assertEquals(0.08, t.maxGlareRatio)
        assertEquals(3, t.stabilityFrameCount)
        assertEquals(2.seconds, t.holdStillDuration)
        assertEquals(0.02, t.maxCenterJitter)
        assertEquals(2.seconds, t.flipGracePeriod)
        assertEquals(8.seconds, t.autoCaptureTimeout)
        assertEquals(15.seconds, t.manualShutterCeiling)
        assertEquals(900.milliseconds, t.sideCapturedDisplay)
        assertEquals(1.4.seconds, t.doneDisplay)
        assertEquals(1.2.seconds, t.classifierHoldDuration)
        assertEquals(4.seconds, t.classifierWaitLimit)
        assertEquals(1.5.seconds, t.steadyCaptureDuration)
        assertEquals(0.6, t.relativeSharpnessFloor)
        assertEquals(2.seconds, t.sharpnessWindow)
        assertEquals(0.8.seconds, t.sharpnessWaitLimit)
        assertEquals(0.5, CaptureStagePresenter.SETTLE)
        assertEquals(1.6, CaptureStage.Flip.minimumShow)
        assertEquals(0.0, CaptureStage.HoldStill.minimumShow)
    }

    @Test
    fun `a stage carries the iOS instruction and kind label`() {
        assertEquals(
            UiText.Res(
                R.string.deepidv_this_looks_like_fmt_is_this_the_right_document,
                listOf(UiText.Res(R.string.deepidv_a_passport)),
            ),
            CaptureStage.WrongDocument(DocumentClassKind.PASSPORT).defaultText,
        )
        assertEquals(
            UiText.Res(R.string.deepidv_turn_your_card_to_landscape),
            CaptureStage.of(CaptureGuidance.TurnToLandscape).defaultText,
        )
        assertEquals(UiText.Res(R.string.deepidv_a_drivers_license), CaptureStage.kindLabel(DocumentClassKind.DRIVERS_LICENCE))
        assertEquals(UiText.Res(R.string.deepidv_a_government_id), CaptureStage.kindLabel(DocumentClassKind.FEDERAL))
    }

    @Test
    fun `the quality box gives its area and its margin from the nearest edge`() {
        val quality = CaptureQuality(
            documentDetected = true,
            boundingBox = NormRect(left = 0.1, top = 0.2, right = 0.7, bottom = 0.95),
        )
        assertEquals(0.6 * 0.75, assertNotNull(quality.boxArea), 1e-12)
        assertEquals(0.05, assertNotNull(quality.edgeMargin), 1e-12)
        assertNull(CaptureQuality(documentDetected = true).boxArea)
        assertNull(CaptureQuality(documentDetected = true).edgeMargin)
    }
}
