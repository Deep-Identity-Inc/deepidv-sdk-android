package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.LumaPlane
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A greyscale frame drawn by hand.
 *
 * Synthetic rather than a fixture image: an edge detector's behaviour is only
 * checkable when the answer is known exactly, and a photo of a real card would
 * make every assertion a tolerance argument.
 */
private class TestFrame(val width: Int, val height: Int, background: Int = 30) {

    var bytes = ByteArray(width * height) { background.toByte() }

    fun fill(left: Int, top: Int, right: Int, bottom: Int, value: Int) {
        for (y in top..bottom) {
            for (x in left..right) {
                bytes[y * width + x] = value.toByte()
            }
        }
    }

    /** A two-pixel checkerboard — the finest detail the frame can hold. */
    fun texture(left: Int, top: Int, right: Int, bottom: Int, dark: Int, light: Int) {
        for (y in top..bottom) {
            for (x in left..right) {
                val value = if ((x / 2 + y / 2) % 2 == 0) dark else light
                bytes[y * width + x] = value.toByte()
            }
        }
    }

    /** Averages each pixel with its neighbours, standing in for a lens out of focus. */
    fun blur(passes: Int) {
        repeat(passes) {
            val source = bytes
            val blurred = source.copyOf()
            for (y in 1 until height - 1) {
                for (x in 1 until width - 1) {
                    var total = 0
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            total += source[(y + dy) * width + x + dx].toInt() and 0xFF
                        }
                    }
                    blurred[y * width + x] = (total / 9).toByte()
                }
            }
            bytes = blurred
        }
    }

    fun toFrame(): CameraFrame = CameraFrame(
        index = 0,
        luma = LumaPlane(width, height, width, bytes),
    )
}

class GuideRectDocumentEvaluatorTest {

    private val evaluator = GuideRectDocumentEvaluator()

    // The same geometry the overlay draws, so the guide the test measures against
    // is the one a person would actually see.
    private val guide = documentGuideRect(width = 400f, height = 400f, inset = 24f)

    private fun quality(frame: CameraFrame) =
        evaluator.quality(frame, DocumentType.ID_CARD, guide)

    /** A card drawn to exactly fill the guide. */
    private fun cardFrame(cardLuma: Int = 220): TestFrame = TestFrame(400, 400).apply {
        fill(left = 24, top = 89, right = 376, bottom = 311, value = cardLuma)
    }

    @Test
    fun `an empty scene holds no document`() {
        assertFalse(quality(TestFrame(400, 400).toFrame()).documentDetected)
    }

    @Test
    fun `a frame with no pixels at all holds no document`() {
        assertFalse(quality(CameraFrame(index = 0)).documentDetected)
    }

    @Test
    fun `a card filling the guide is found`() {
        assertTrue(quality(cardFrame().toFrame()).documentDetected)
    }

    @Test
    fun `a found card measures the size and shape it was drawn at`() {
        val result = quality(cardFrame().toFrame())

        assertTrue(result.fillRatio > 0.55, "fillRatio was ${result.fillRatio}")
        assertTrue(
            abs(result.aspectRatio - 1.586) < 0.1,
            "aspectRatio was ${result.aspectRatio}",
        )
    }

    @Test
    fun `a centred card reports a centred position`() {
        val center = assertNotNull(quality(cardFrame().toFrame()).center)

        assertTrue(abs(center.x - 0.5) < 0.03, "x was ${center.x}")
        assertTrue(abs(center.y - 0.5) < 0.03, "y was ${center.y}")
    }

    @Test
    fun `detail in the document reads as sharp`() {
        val detailed = cardFrame().apply {
            texture(left = 24, top = 89, right = 376, bottom = 311, dark = 30, light = 220)
        }

        assertTrue(
            quality(detailed.toFrame()).sharpness > 150.0,
            "sharpness was ${quality(detailed.toFrame()).sharpness}",
        )
    }

    @Test
    fun `the same document out of focus reads as far less sharp`() {
        val detailed = cardFrame().apply {
            texture(left = 24, top = 89, right = 376, bottom = 311, dark = 30, light = 220)
        }
        val sharp = quality(detailed.toFrame()).sharpness

        detailed.blur(passes = 3)
        val blurred = quality(detailed.toFrame()).sharpness

        assertTrue(blurred < sharp / 4, "blurred $blurred was not far below sharp $sharp")
    }

    @Test
    fun `a document washed out by reflections reports glare`() {
        assertTrue(
            quality(cardFrame(cardLuma = 250).toFrame()).glareRatio > 0.08,
            "glareRatio was ${quality(cardFrame(cardLuma = 250).toFrame()).glareRatio}",
        )
    }

    @Test
    fun `a normally lit document reports none`() {
        assertEquals(0.0, quality(cardFrame().toFrame()).glareRatio)
    }

    @Test
    fun `a guide measured on a taller screen is found where it lands in the wider frame`() {
        // A 9:20 screen showing a 9:16 frame centre-cropped: the screen sees the
        // middle 80 % of the frame's width. A card drawn there — where the guide
        // actually points — must be found; the same card at the screen's own
        // coordinates, which the old code would have measured, must not.
        val screenGuide = documentGuideRect(width = 360f, height = 800f, inset = 24f)
        val frame = TestFrame(450, 800)
        val framed = screenGuide.inFrame(450, 800)
        frame.fill(
            left = (framed.left * 450).toInt(),
            top = (framed.top * 800).toInt(),
            right = (framed.right * 450).toInt(),
            bottom = (framed.bottom * 800).toInt(),
            value = 220,
        )

        assertTrue(evaluator.quality(frame.toFrame(), DocumentType.ID_CARD, screenGuide).documentDetected)
        assertFalse(
            evaluator.quality(
                frame.toFrame(),
                DocumentType.ID_CARD,
                screenGuide.copy(viewAspect = null),
            ).documentDetected,
        )
    }

    @Test
    fun `mapping a guide into a frame of the same shape changes nothing`() {
        val guide = documentGuideRect(width = 400f, height = 400f, inset = 24f)
        val same = guide.inFrame(800, 800)

        assertEquals(guide.left, same.left, 1e-6f)
        assertEquals(guide.top, same.top, 1e-6f)
        assertEquals(guide.right, same.right, 1e-6f)
        assertEquals(guide.bottom, same.bottom, 1e-6f)
    }

    @Test
    fun `mapping into a wider frame shrinks and centres the guide horizontally`() {
        // Full-width guide on a square screen, shown centre-cropped from a 2:1 frame:
        // the screen sees the middle half of the frame's width.
        val guide = GuideRect(0f, 0.25f, 1f, 0.75f, viewAspect = 1f).inFrame(200, 100)

        assertEquals(0.25f, guide.left, 1e-6f)
        assertEquals(0.75f, guide.right, 1e-6f)
        assertEquals(0.25f, guide.top, 1e-6f)
        assertEquals(0.75f, guide.bottom, 1e-6f)
    }

    @Test
    fun `mapping into a taller frame shrinks and centres the guide vertically`() {
        val guide = GuideRect(0.25f, 0f, 0.75f, 1f, viewAspect = 1f).inFrame(100, 200)

        assertEquals(0.25f, guide.left, 1e-6f)
        assertEquals(0.75f, guide.right, 1e-6f)
        assertEquals(0.25f, guide.top, 1e-6f)
        assertEquals(0.75f, guide.bottom, 1e-6f)
    }

    @Test
    fun `a card that only reaches three of the four borders is not found`() {
        // Cropped on the right: three straight edges is a document hanging out of
        // frame, which the fit hint exists for.
        val cropped = TestFrame(400, 400).apply {
            fill(left = 24, top = 89, right = 300, bottom = 311, value = 220)
        }

        assertFalse(quality(cropped.toFrame()).documentDetected)
    }
}
