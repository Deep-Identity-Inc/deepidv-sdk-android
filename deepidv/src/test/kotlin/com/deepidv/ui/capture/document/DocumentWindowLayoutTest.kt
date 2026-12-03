package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ports of the layout and "close enough follows the drawn frame" tests of
// CaptureStageTests.swift. Sizes are iOS points, passed as pixels at density 1.
class DocumentWindowLayoutTest {

    private val sideMargin = DocumentWindowLayout.SIDE_MARGIN_DP
    private val centerOffset = DocumentWindowLayout.CENTER_OFFSET_DP

    private fun window(width: Float, height: Float, aspect: Float) =
        DocumentWindowLayout.window(width, height, aspect, sideMargin, centerOffset)

    // iOS: theWindowFitsTheScreenAndKeepsTheDocumentShape
    @Test
    fun `the window fits the screen and keeps the document shape`() {
        val sizes = listOf(1366f to 1024f, 1024f to 1366f, 393f to 852f, 852f to 393f)
        for ((width, height) in sizes) {
            for (aspect in listOf(1.586f, 1.42f)) {
                val window = window(width, height, aspect)
                val case = "${width}x$height aspect $aspect"
                assertTrue(abs(window.width / window.height - aspect) < 0.001f, case)
                assertTrue(window.width <= width * DocumentWindowLayout.MAX_WINDOW_WIDTH + 0.001f, case)
                assertTrue(window.height <= height * DocumentWindowLayout.MAX_WINDOW_HEIGHT + 0.001f, case)
                assertTrue(window.left >= 0f && window.right <= width, case)
                assertTrue(abs(window.center.x - width / 2) < 0.001f, case)
            }
        }
    }

    // iOS: aCardThatFillsTheDrawnFrameIsCloseEnough
    @Test
    fun `a card that fills the drawn frame is close enough`() {
        // Tablet landscape: the window is drawn on 1366×1024, over a 4∶3 camera frame.
        val width = 1366f
        val height = 1024f
        val window = window(width, height, 1.586f)
        val share = (window.width / width).toDouble()
        val fill = DocumentCaptureAnalyzer.guideFill(
            widthShare = share, screenAspect = (width / height).toDouble(),
            frameAspect = 4.0 / 3.0, share = DocumentCaptureTunables().guideFillShare,
        )
        val analyzer = DocumentCaptureAnalyzer(DocumentType.DRIVERS_LICENSE)
        analyzer.guideFill = fill
        // A card across 90% of the drawn window passes the distance check …
        val filling = CaptureQuality(
            documentDetected = true, fillRatio = share * 0.9,
            aspectRatio = 1.586, sharpness = 300.0, glareRatio = 0.0,
        )
        assertNull(analyzer.assess(filling))
        // … one across half of it is still asked to come closer.
        val far = filling.copy(fillRatio = share * 0.5)
        assertEquals(CaptureGuidance.MoveCloser, analyzer.assess(far))
    }

    // iOS: theDrawnFrameNeverAsksForMoreThanTheDefault
    @Test
    fun `the drawn frame never asks for more than the default`() {
        val analyzer = DocumentCaptureAnalyzer(DocumentType.DRIVERS_LICENSE)
        assertEquals(DocumentCaptureTunables().minFillRatio, analyzer.minFill)
        analyzer.guideFill = 0.9
        assertEquals(DocumentCaptureTunables().minFillRatio, analyzer.minFill)
        analyzer.guideFill = 0.4
        assertEquals(0.4, analyzer.minFill)
    }

    // iOS: aNarrowScreenSeesLessOfTheCameraFrame
    @Test
    fun `a narrow screen sees less of the camera frame`() {
        // A phone in portrait shows the middle of a 3∶4 frame: the window's share of
        // the screen is a smaller share of the frame.
        val fill = DocumentCaptureAnalyzer.guideFill(
            widthShare = 0.8, screenAspect = 393.0 / 852.0, frameAspect = 3.0 / 4.0, share = 1.0,
        )
        assertTrue(abs(fill - 0.8 * (393.0 / 852.0) / 0.75) < 1e-9)
    }

    @Test
    fun `the worked example asks a portrait phone for about 0·37 of the frame`() {
        // B §1.4: a 390×844 phone, its 0.8-wide window, a 3∶4 portrait frame.
        val fill = DocumentCaptureAnalyzer.guideFill(0.8, 390.0 / 844, 0.75, 0.75)
        assertEquals(0.37, fill, 0.005)
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        analyzer.guideFill = fill
        assertEquals(fill, analyzer.minFill)
    }

    @Test
    fun `the window sits a touch below the middle and its guide is normalised to the screen`() {
        val window = window(393f, 852f, 1.586f)
        // 0.8 of the width (314.4) is narrower than the width less the margins (337).
        assertEquals(393f * 0.8f, window.width, 0.001f)
        // Below 280 wide the margins bind instead: 100 − 56 = 44 < 80.
        assertEquals(100f - 2 * sideMargin, window(100f, 852f, 1.586f).width, 0.001f)
        assertEquals(852f / 2 + centerOffset, window.center.y, 0.001f)

        val guide = DocumentWindowLayout.windowGuide(window, 393f, 852f)
        assertEquals(window.left / 393f, guide.left)
        assertEquals(window.top / 852f, guide.top)
        assertEquals(window.right / 393f, guide.right)
        assertEquals(window.bottom / 852f, guide.bottom)
        assertEquals(393f / 852f, guide.viewAspect)
    }

    @Test
    fun `a passport window is drawn at the data-page shape and every other type at the card shape`() {
        assertEquals(1.42f, DocumentWindowLayout.guideAspect(DocumentType.PASSPORT))
        assertEquals(1.586f, DocumentWindowLayout.guideAspect(DocumentType.ID_CARD))
        assertEquals(1.586f, DocumentWindowLayout.guideAspect(DocumentType.DRIVERS_LICENSE))
        assertEquals(1.586f, DocumentWindowLayout.guideAspect(DocumentType.AUTO))
        assertEquals(listOf(1.15, 1.42), DocumentCaptureAnalyzer.aspectTargets(DocumentType.PASSPORT))
        assertEquals(listOf(1.586), DocumentCaptureAnalyzer.aspectTargets(DocumentType.ID_CARD))
        assertEquals(listOf(1.586), DocumentCaptureAnalyzer.aspectTargets(DocumentType.DRIVERS_LICENSE))
        assertEquals(listOf(1.15, 1.42, 1.586), DocumentCaptureAnalyzer.aspectTargets(DocumentType.AUTO))
        assertEquals(18f, DocumentWindowLayout.RADIUS_DP)
        assertEquals(0.8f, DocumentWindowLayout.MAX_WINDOW_WIDTH)
        assertEquals(0.56f, DocumentWindowLayout.MAX_WINDOW_HEIGHT)
        assertEquals(28f, DocumentWindowLayout.SIDE_MARGIN_DP)
        assertEquals(12f, DocumentWindowLayout.CENTER_OFFSET_DP)
    }

    @Test
    fun `a nan aspect ratio between screen and frame sees the whole frame as iOS does`() {
        // Swift's min(1, .nan) is 1; Kotlin's min would give NaN.
        assertEquals(0.6, DocumentCaptureAnalyzer.guideFill(0.8, Double.NaN, 0.75, 0.75), 1e-12)
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)
        analyzer.guideFill = Double.NaN
        assertEquals(DocumentCaptureTunables().minFillRatio, analyzer.minFill)
    }
}
