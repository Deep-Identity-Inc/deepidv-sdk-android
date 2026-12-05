package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.ui.capture.LumaPlane
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GradientProjectionDetectorTest {

    private val detector = GradientProjectionDetector()

    /** With no type picked: any ID-1 card or passport shape. */
    private fun detect(plane: LumaPlane) =
        detector.detect(plane, DocumentCaptureAnalyzer.aspectTargets(DocumentType.AUTO))

    @Test
    fun `a landscape card is boxed`() {
        val detection = assertNotNull(detect(SyntheticLuma.card(card = LANDSCAPE)))

        assertBoxNear(LANDSCAPE, detection.box)
        assertFalse(detection.isPortrait)
        assertTrue(detection.confidence >= 0.5, "confidence ${detection.confidence}")
    }

    @Test
    fun `a card held sideways is portrait`() {
        val card = NormRect(0.245, 0.2, 0.75, 0.8) // 121 × 192 px in 240 × 320
        val plane = SyntheticLuma.card(width = 240, height = 320, card = card)

        val detection = assertNotNull(detect(plane))

        assertBoxNear(card, detection.box)
        assertTrue(detection.isPortrait)
    }

    @Test
    fun `a card away from the middle is still found`() {
        val card = NormRect(0.05, 0.06, 0.45, 0.396) // 128 × 81 px, top-left quadrant

        val detection = assertNotNull(detect(SyntheticLuma.card(card = card)))

        assertBoxNear(card, detection.box)
    }

    @Test
    fun `an open passport booklet is boxed at its own shape`() {
        val card = NormRect(0.24, 0.2, 0.7575, 0.8) // 165.6 × 144 px, aspect 1.15

        val detection = assertNotNull(detect(SyntheticLuma.card(card = card)))

        assertBoxNear(card, detection.box)
        val aspect = pixelAspect(detection.box, 320, 240)
        assertTrue(abs(aspect - 1.15) <= 0.05, "aspect $aspect")
        assertFalse(detection.isPortrait)
    }

    @Test
    fun `an empty frame finds nothing`() {
        assertNull(detect(SyntheticLuma.card(card = null)))
    }

    @Test
    fun `noise alone finds nothing`() {
        assertNull(detect(SyntheticLuma.card(card = null, noise = 60)))
    }

    @Test
    fun `a table edge alone finds nothing`() {
        assertNull(detect(SyntheticLuma.card(card = null, lines = listOf(150))))
    }

    @Test
    fun `a low-contrast card is still found`() {
        val plane = SyntheticLuma.card(card = LANDSCAPE, fill = 70, noise = 8)

        val detection = assertNotNull(detect(plane))

        assertBoxNear(LANDSCAPE, detection.box)
    }

    @Test
    fun `a card cut off by the frame edge is not found`() {
        val card = NormRect(0.45, 0.25, 1.05, 0.755)

        assertNull(detect(SyntheticLuma.card(card = card)))
    }

    @Test
    fun `a large plane is downscaled before the search`() {
        val small = assertNotNull(detect(SyntheticLuma.card(card = LANDSCAPE)))

        val large = assertNotNull(
            detect(SyntheticLuma.card(width = 1280, height = 960, card = LANDSCAPE)),
        )

        assertBoxNear(small.box, large.box)
        assertBoxNear(LANDSCAPE, large.box)
        assertFalse(large.isPortrait)
    }

    @Test
    fun `a card resting on a larger sheet is boxed, not the sheet`() {
        // White paper under a mid-grey card: both are clean closed rectangles.
        val plane = SyntheticLuma.card(card = SHEET, fill = 230)
        SyntheticLuma.paint(plane, LANDSCAPE, 120)

        val detection = assertNotNull(detect(plane))

        assertBoxNear(LANDSCAPE, detection.box)
    }

    @Test
    fun `a card inside a rectangular line frame is boxed, not the frame`() {
        val plane = SyntheticLuma.card(card = LANDSCAPE)
        SyntheticLuma.outline(plane, SHEET, 200)

        val detection = assertNotNull(detect(plane))

        assertBoxNear(LANDSCAPE, detection.box)
    }

    @Test
    fun `a card with a full-width line across the frame is still the card`() {
        val plane = SyntheticLuma.card(card = LANDSCAPE, lines = listOf(30))

        val detection = assertNotNull(detect(plane))

        assertBoxNear(LANDSCAPE, detection.box)
    }

    @Test
    fun `a dark card on a light surface is boxed`() {
        val plane = SyntheticLuma.card(card = LANDSCAPE, background = 220, fill = 60)

        val detection = assertNotNull(detect(plane))

        assertBoxNear(LANDSCAPE, detection.box)
    }

    @Test
    fun `rows longer than the width are read by their stride`() {
        val plane = SyntheticLuma.padded(SyntheticLuma.card(card = LANDSCAPE), padding = 64)

        val detection = assertNotNull(detect(plane))

        assertBoxNear(LANDSCAPE, detection.box)
    }

    private fun pixelAspect(box: NormRect, width: Int, height: Int): Double {
        val w = box.width * width
        val h = box.height * height
        return max(w, h) / min(w, h)
    }

    private fun assertBoxNear(expected: NormRect, actual: NormRect, tolerance: Double = 0.02) {
        val sides = listOf(
            expected.left to actual.left,
            expected.top to actual.top,
            expected.right to actual.right,
            expected.bottom to actual.bottom,
        )
        assertTrue(
            sides.all { (e, a) -> abs(e - a) <= tolerance },
            "expected $expected, got $actual",
        )
    }

    private companion object {
        /** An ID-1 card, 192 × 121 px (≈ 1.586) in a 320 × 240 plane. */
        val LANDSCAPE = NormRect(0.2, 0.25, 0.8, 0.755)

        /** A sheet (or drawn frame) around [LANDSCAPE]: 256 × 192 px, aspect 1.33. */
        val SHEET = NormRect(0.1, 0.1, 0.9, 0.9)
    }
}
