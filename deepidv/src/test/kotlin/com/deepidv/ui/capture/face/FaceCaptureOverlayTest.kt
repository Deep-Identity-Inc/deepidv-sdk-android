package com.deepidv.ui.capture.face

import androidx.compose.ui.graphics.Color
import com.deepidv.ui.capture.layout.instructionDescription
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FaceCaptureOverlayTest {

    // iOS: theFaceOvalFitsTheScreen
    @Test
    fun `the face oval fits the screen`() {
        for ((w, h) in listOf(1366f to 1024f, 1024f to 1366f, 393f to 852f)) {
            val oval = faceOval(w, h, density = 1f)
            assertTrue(oval.left >= 0f && oval.right <= w, "inside the width at ${w}x$h: $oval")
            // Room above for the words and below for the note.
            assertTrue(oval.top > 90f && oval.bottom < h - 60f, "room above and below at ${w}x$h: $oval")
            // The grow-in shrinks it about the same centre.
            val small = faceOval(w, h, density = 1f, scale = 0.88f)
            assertTrue(abs(small.center.x - oval.center.x) < 0.01f && abs(small.center.y - oval.center.y) < 0.01f)
            assertTrue(small.width < oval.width)
        }
    }

    @Test
    fun `the oval sizes in dp, so density scales the caps`() {
        // A wide screen at 2x: capped at 460 dp wide, 1.35 times as tall, 12 dp above the middle.
        val oval = faceOval(3000f, 2400f, density = 2f)
        assertEquals(920f, oval.width, 0.01f)
        assertEquals(1242f, oval.height, 0.01f)
        assertEquals((2400f - 1242f) / 2f - 24f, oval.top, 0.01f)
    }

    @Test
    fun `the ring starts at twelve o'clock and runs clockwise`() {
        val oval = faceOval(393f, 852f, density = 1f)
        val full = ovalRingPoints(oval, progress = 1f)
        assertEquals(oval.center.x, full.first().x, 0.5f)
        assertEquals(oval.top, full.first().y, 0.5f)

        val quarter = ovalRingPoints(oval, progress = 0.25f)
        assertEquals(oval.right, quarter.last().x, 0.5f)
        assertEquals(oval.center.y, quarter.last().y, 0.5f)
        // Clockwise on screen: the second point is right of the top.
        assertTrue(quarter[1].x > oval.center.x)
    }

    @Test
    fun `no progress draws no ring`() {
        val oval = faceOval(393f, 852f, density = 1f)
        assertTrue(ovalRingPoints(oval, progress = 0f).isEmpty())
        assertTrue(ovalRingPoints(oval, progress = -1f).isEmpty())
        // Over-full is clamped to one lap.
        assertEquals(ovalRingPoints(oval, 1f), ovalRingPoints(oval, 2f))
    }

    @Test
    fun `only six-digit hex parses`() {
        assertEquals(Color(0xFFFF0000), parseHexColor("#FF0000"))
        assertEquals(Color(0xFF00FF7F), parseHexColor("#00ff7f"))
        assertNull(parseHexColor("red"))
        assertNull(parseHexColor("#F00"))
        assertNull(parseHexColor(""))
        assertNull(parseHexColor("FF0000"))
        assertNull(parseHexColor("#FF00000"))
        assertNull(parseHexColor("#GG0000"))
    }

    @Test
    fun `the instruction is read as the title then the subtitle`() {
        assertEquals(
            "Hold still. Keep looking at the screen",
            instructionDescription("Hold still", "Keep looking at the screen"),
        )
        assertEquals("Hold still", instructionDescription("Hold still", null))
    }

    @Test
    fun `the first flash colour snaps in, later ones blend`() {
        assertTrue(flashTintSnaps(previous = Color.Transparent))
        assertTrue(!flashTintSnaps(previous = Color(0xFFFF0000)))
    }
}
