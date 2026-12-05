package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.LumaPlane
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DetectorDocumentEvaluatorTest {

    private fun evaluator(detection: DocumentDetection?) =
        DetectorDocumentEvaluator(detector = { _, _ -> detection })

    private fun quality(evaluator: DetectorDocumentEvaluator, plane: LumaPlane) =
        evaluator.quality(CameraFrame(index = 0, luma = plane), DocumentType.ID_CARD)

    @Test
    fun `the reading comes from the detection`() {
        val box = NormRect(0.1, 0.2, 0.7, 0.6) // 192 × 96 px in 320 × 240
        val evaluator = evaluator(DocumentDetection(box, isPortrait = true, confidence = 0.9))

        val quality = quality(evaluator, SyntheticLuma.card(card = box))

        assertTrue(quality.documentDetected)
        assertEquals(box.width, quality.fillRatio, 1e-9)
        assertEquals(2.0, quality.aspectRatio, 1e-9)
        assertEquals(0.4, quality.center!!.x, 1e-9)
        assertEquals(0.4, quality.center.y, 1e-9)
        assertEquals(box, quality.boundingBox)
        assertTrue(quality.isPortrait)
    }

    @Test
    fun `the aspect is measured in pixels, long side over short`() {
        val box = NormRect(0.25, 0.1, 0.5, 0.9) // 80 × 192 px in 320 × 240
        val evaluator = evaluator(DocumentDetection(box, isPortrait = false, confidence = 0.9))

        val quality = quality(evaluator, SyntheticLuma.card(card = box))

        assertEquals(2.4, quality.aspectRatio, 1e-9)
        assertFalse(quality.isPortrait)
    }

    @Test
    fun `a blurred card is less sharp than a crisp one`() {
        val evaluator = evaluator(DocumentDetection(CARD, isPortrait = false, confidence = 0.9))

        val crisp = quality(evaluator, SyntheticLuma.card(card = CARD, noise = 20))
        val blurred = quality(evaluator, SyntheticLuma.card(card = CARD, noise = 20, blur = 2))

        assertTrue(
            blurred.sharpness < crisp.sharpness,
            "blurred ${blurred.sharpness}, crisp ${crisp.sharpness}",
        )
    }

    @Test
    fun `a blown-out patch reads as glare`() {
        val evaluator = evaluator(DocumentDetection(CARD, isPortrait = false, confidence = 0.9))
        val clean = SyntheticLuma.card(card = CARD)
        val glaring = SyntheticLuma.card(card = CARD)
        // The card's left half, top half: a quarter of it blown out.
        for (y in 60 until 120) {
            for (x in 64 until 160) glaring.bytes[y * glaring.rowStride + x] = 255.toByte()
        }

        assertEquals(0.0, quality(evaluator, clean).glareRatio)
        val glare = quality(evaluator, glaring).glareRatio
        assertTrue(abs(glare - 0.25) <= 0.05, "glare $glare")
    }

    @Test
    fun `the detector is told the shapes the picked type may have`() {
        var seen: List<Double>? = null
        val evaluator = DetectorDocumentEvaluator(detector = { _, aspects -> seen = aspects; null })

        evaluator.quality(CameraFrame(index = 0, luma = SyntheticLuma.card(card = CARD)), DocumentType.PASSPORT)

        assertEquals(DocumentCaptureAnalyzer.aspectTargets(DocumentType.PASSPORT), seen)
    }

    @Test
    fun `no detection is not detected`() {
        val quality = quality(evaluator(null), SyntheticLuma.card(card = CARD))

        assertEquals(CaptureQuality(documentDetected = false), quality)
    }

    @Test
    fun `a frame without a luma plane is not detected`() {
        val evaluator = evaluator(DocumentDetection(CARD, isPortrait = false, confidence = 0.9))

        val quality = evaluator.quality(CameraFrame(index = 0), DocumentType.ID_CARD)

        assertEquals(CaptureQuality(documentDetected = false), quality)
    }

    private companion object {
        /** Pixels 64..255 × 60..180 of a 320 × 240 plane. */
        val CARD = NormRect(0.2, 0.25, 0.8, 0.75)
    }
}
