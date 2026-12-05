package com.deepidv.ui.capture.document

import com.deepidv.R
import com.deepidv.classifier.DocumentClassKind
import com.deepidv.ui.capture.document.CaptureStage.Captured
import com.deepidv.ui.capture.document.CaptureStage.Checking
import com.deepidv.ui.capture.document.CaptureStage.FindDocument
import com.deepidv.ui.capture.document.CaptureStage.Flip
import com.deepidv.ui.capture.document.CaptureStage.HealthCard
import com.deepidv.ui.capture.document.CaptureStage.HoldStill
import com.deepidv.ui.capture.document.CaptureStage.Processing
import com.deepidv.ui.capture.document.CaptureStage.TurnOver
import com.deepidv.ui.capture.document.classifier.ShownDocument
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.components.DeepIDVHaptic
import com.deepidv.ui.components.kit.ProgressTone
import com.deepidv.ui.document.DocumentNames
import com.deepidv.ui.localization.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// The camera screen's state → presentation decisions (iOS CaptureOverlayView).
class CapturePresentationTest {

    private val adjustments = Adjustment.entries.map { CaptureStage.Adjust(it) }
    private val wrongDocuments = DocumentClassKind.entries.map { CaptureStage.WrongDocument(it) }
    private val everyStage: List<CaptureStage> =
        listOf(FindDocument) + adjustments + listOf(Checking, TurnOver) + wrongDocuments +
            listOf(HealthCard, HoldStill, Captured, Flip, Processing)

    private val ontarioLicence = ShownDocument("ca_on_dl", confirmed = true)
    private val ontarioLabel = assertNotNull(DocumentNames.label("ca_on_dl"))

    @Test
    fun `the screen follows the stage and side, and a refused camera wins`() {
        for (stage in everyStage) {
            for (finalSide in listOf(false, true)) {
                assertEquals(
                    CaptureScreen.PERMISSION,
                    captureScreen(stage, isFinalSide = finalSide, permissionDenied = true),
                    "$stage",
                )
                val expected = when {
                    stage == Flip -> CaptureScreen.FLIP
                    stage == Processing -> CaptureScreen.DONE_ANALYZING
                    stage == Captured && finalSide -> CaptureScreen.DONE
                    else -> CaptureScreen.CAMERA
                }
                assertEquals(expected, captureScreen(stage, isFinalSide = finalSide, permissionDenied = false), "$stage")
            }
        }
        assertEquals(CaptureScreen.CAMERA, captureScreen(Captured, isFinalSide = false, permissionDenied = false))
        assertEquals(CaptureScreen.DONE, captureScreen(Captured, isFinalSide = true, permissionDenied = false))
    }

    @Test
    fun `each stage has the iOS tone`() {
        assertEquals(ProgressTone.IDLE, FindDocument.tone())
        adjustments.forEach { assertEquals(ProgressTone.ACTIVE, it.tone(), "$it") }
        assertEquals(ProgressTone.ACTIVE, Checking.tone())
        assertEquals(ProgressTone.WARNING, TurnOver.tone())
        wrongDocuments.forEach { assertEquals(ProgressTone.WARNING, it.tone(), "$it") }
        assertEquals(ProgressTone.ERROR, HealthCard.tone())
        listOf(HoldStill, Captured, Flip, Processing).forEach { assertEquals(ProgressTone.SUCCESS, it.tone(), "$it") }
    }

    @Test
    fun `the pill names the document, or what is wrong with it`() {
        val pending = ShownDocument("ca_on_dl", confirmed = false)
        val scanning = listOf(FindDocument) + adjustments + listOf(Checking, TurnOver, HoldStill)
        for (stage in scanning) {
            assertEquals(CapturePill.Document(ontarioLabel, confirmed = true), capturePill(stage, ontarioLicence), "$stage")
            assertEquals(CapturePill.Document(ontarioLabel, confirmed = false), capturePill(stage, pending), "$stage")
            assertNull(capturePill(stage, null), "$stage")
            // An id the SDK cannot name is not shown, never as the raw id.
            assertNull(capturePill(stage, ShownDocument("xx_unknown_card", confirmed = true)), "$stage")
        }
        for (kind in DocumentClassKind.entries) {
            val expected = CapturePill.Warning(DocumentNames.title(kind))
            assertEquals(expected, capturePill(CaptureStage.WrongDocument(kind), ontarioLicence), "$kind")
            assertEquals(expected, capturePill(CaptureStage.WrongDocument(kind), null), "$kind")
        }
        assertEquals(
            CapturePill.Error(UiText.Res(R.string.deepidv_health_card)),
            capturePill(HealthCard, ontarioLicence),
        )
        assertEquals(CapturePill.Error(UiText.Res(R.string.deepidv_health_card)), capturePill(HealthCard, null))
        for (stage in listOf(Captured, Flip, Processing)) {
            assertNull(capturePill(stage, ontarioLicence), "$stage")
        }
    }

    @Test
    fun `the progress bar sweeps while checking and fills while holding still`() {
        for (stage in everyStage) {
            val expected = when (stage) {
                Checking -> CaptureProgress.Sweep
                HoldStill -> CaptureProgress.Fill(0.4f)
                else -> null
            }
            assertEquals(expected, captureProgress(stage, holdProgress = 0.4f), "$stage")
        }
        assertEquals(CaptureProgress.Fill(0f), captureProgress(HoldStill, holdProgress = 0f))
        assertEquals(CaptureProgress.Fill(1f), captureProgress(HoldStill, holdProgress = 1f))
    }

    @Test
    fun `a capture buzzes success and a problem buzzes a warning`() {
        for (stage in everyStage) {
            val expected = when (stage) {
                Captured -> DeepIDVHaptic.SUCCESS
                HealthCard, is CaptureStage.WrongDocument -> DeepIDVHaptic.WARNING
                else -> null
            }
            assertEquals(expected, stageHaptic(stage), "$stage")
        }
    }

    @Test
    fun `the window pulses only while looking for the document and motion is on`() {
        for (stage in everyStage) {
            assertEquals(stage == FindDocument, windowPulses(stage, reduceMotion = false), "$stage")
            assertEquals(false, windowPulses(stage, reduceMotion = true), "$stage")
        }
    }

    @Test
    fun `the one live region carries the stage's words on every screen but camera off`() {
        val copy = CaptureCopy(UiText.Res(R.string.deepidv_hold_still), null)
        for (screen in CaptureScreen.entries) {
            val expected = if (screen == CaptureScreen.PERMISSION) null else copy
            assertEquals(expected, captureAnnouncement(screen, copy), "$screen")
        }
    }
}
