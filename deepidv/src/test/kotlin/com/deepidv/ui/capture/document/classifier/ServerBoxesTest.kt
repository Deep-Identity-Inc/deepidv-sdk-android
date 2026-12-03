package com.deepidv.ui.capture.document.classifier

import com.deepidv.ui.capture.document.NormRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// The classifier's card box, mapped from the pixels of the image sent back into
// the upright camera frame, and the rules for when a frame may be measured on it.
class ServerBoxesTest {

    private fun assertRect(expected: NormRect, actual: NormRect?) {
        val rect = assertNotNull(actual)
        assertEquals(expected.left, rect.left, 1e-9, "left of $rect")
        assertEquals(expected.top, rect.top, 1e-9, "top of $rect")
        assertEquals(expected.right, rect.right, 1e-9, "right of $rect")
        assertEquals(expected.bottom, rect.bottom, 1e-9, "bottom of $rect")
    }

    // MARK: Mapping

    @Test
    fun `an image sent the right way up maps through the crop`() {
        // The crop is the left half of the frame, from 0.2 to 0.6 down; sent 1000x500.
        val sent = SentImage(1000, 500, NormRect(0.0, 0.2, 0.5, 0.6), rotation = 0)

        val box = ServerBoxes.toFrame(listOf(100.0, 50.0, 900.0, 450.0), sent)

        // x: 0 + 0.1 * 0.5 = 0.05 .. 0 + 0.9 * 0.5 = 0.45; y: 0.2 + 0.1 * 0.4 = 0.24 .. 0.2 + 0.9 * 0.4 = 0.56.
        assertRect(NormRect(0.05, 0.24, 0.45, 0.56), box)
    }

    @Test
    fun `an image sent turned over is turned back before the crop`() {
        val crop = NormRect(0.1, 0.3, 0.7, 0.9)
        val sent = SentImage(1200, 600, crop, rotation = 180)

        // In the turned image the card is at the bottom right: upright, it is top left.
        val box = ServerBoxes.toFrame(listOf(900.0, 450.0, 1200.0, 600.0), sent)

        // Turned back: x 0..300 of 1200, y 0..150 of 600.
        assertRect(NormRect(0.1, 0.3, 0.1 + 0.25 * 0.6, 0.3 + 0.25 * 0.6), box)
    }

    @Test
    fun `a half-turned image is the same box turned back`() {
        val crop = NormRect(0.05, 0.12, 0.95, 0.88)
        val upright = ServerBoxes.toFrame(listOf(100.0, 80.0, 700.0, 420.0), SentImage(800, 500, crop, 0))
        val turned = ServerBoxes.toFrame(listOf(800.0 - 700.0, 500.0 - 420.0, 800.0 - 100.0, 500.0 - 80.0), SentImage(800, 500, crop, 180))

        assertRect(assertNotNull(upright), turned)
    }

    @Test
    fun `a box past the image is clamped to the frame`() {
        val sent = SentImage(1000, 500, NormRect(0.0, 0.0, 1.0, 1.0), rotation = 0)

        val box = ServerBoxes.toFrame(listOf(-50.0, -20.0, 1100.0, 450.0), sent)

        assertRect(NormRect(0.0, 0.0, 1.0, 0.9), box)
    }

    @Test
    fun `a box over the crop edge is clamped to the frame not the crop`() {
        // A crop at the frame's right edge: past the image's right is past the frame.
        val sent = SentImage(1000, 1000, NormRect(0.6, 0.0, 1.0, 0.4), rotation = 0)

        val box = ServerBoxes.toFrame(listOf(500.0, 500.0, 1500.0, 1000.0), sent)

        assertRect(NormRect(0.8, 0.2, 1.0, 0.4), box)
    }

    @Test
    fun `nothing is mapped without the sent size, the crop, four numbers or an area`() {
        val crop = NormRect(0.0, 0.0, 1.0, 1.0)
        val xyxy = listOf(10.0, 10.0, 90.0, 60.0)
        assertNull(ServerBoxes.toFrame(xyxy, SentImage(0, 0, crop, 0)))
        assertNull(ServerBoxes.toFrame(xyxy, SentImage(100, 100, null, 0)))
        assertNull(ServerBoxes.toFrame(listOf(1.0, 2.0, 3.0), SentImage(100, 100, crop, 0)))
        assertNull(ServerBoxes.toFrame(listOf(50.0, 50.0, 50.0, 80.0), SentImage(100, 100, crop, 0)))
        assertNull(ServerBoxes.toFrame(listOf(Double.NaN, 1.0, 50.0, 80.0), SentImage(100, 100, crop, 0)))
        assertNull(ServerBoxes.toFrame(xyxy, SentImage(100, 100, crop, 90)), "only 0 and 180 are ever sent")
        assertNull(ServerBoxes.toFrame(listOf(-20.0, -20.0, -10.0, -10.0), SentImage(100, 100, crop, 0)), "wholly outside")
    }

    // MARK: When a frame may be measured on it

    private val boxA = NormRect(0.20, 0.30, 0.80, 0.70)
    private val boxNear = NormRect(0.21, 0.30, 0.81, 0.70) // centre 0.01 away
    private val boxFar = NormRect(0.25, 0.30, 0.85, 0.70) // centre 0.05 away

    private fun seen(box: NormRect?, at: Double, score: Double? = 0.96) = ServerBoxAnswer(box, score, at)

    @Test
    fun `two steady fresh high-score boxes are used`() {
        val reading = ServerBoxes.read(seen(boxNear, 1.0), seen(boxA, 0.5), now = 1.2, maxCenterJitter = 0.02)
        assertEquals(ServerBoxStatus.USED, reading.status)
        assertEquals(boxNear, reading.box)
    }

    @Test
    fun `a box is fresh for 700 ms after it arrived`() {
        assertEquals(ServerBoxStatus.USED, ServerBoxes.read(seen(boxA, 1.0), seen(boxA, 0.5), 1.7, 0.02).status)
        val stale = ServerBoxes.read(seen(boxA, 1.0), seen(boxA, 0.5), 1.71, 0.02)
        assertEquals(ServerBoxStatus.STALE, stale.status)
        assertNull(stale.box)
    }

    @Test
    fun `a box scored under 0_90 is not used`() {
        assertEquals(ServerBoxStatus.LOW_SCORE, ServerBoxes.read(seen(boxA, 1.0, 0.89), seen(boxA, 0.5), 1.0, 0.02).status)
        assertEquals(ServerBoxStatus.LOW_SCORE, ServerBoxes.read(seen(boxA, 1.0, null), seen(boxA, 0.5), 1.0, 0.02).status)
        assertEquals(ServerBoxStatus.USED, ServerBoxes.read(seen(boxA, 1.0, 0.90), seen(boxA, 0.5, 0.90), 1.0, 0.02).status)
    }

    @Test
    fun `one box alone is not steady`() {
        assertEquals(ServerBoxStatus.UNSTEADY, ServerBoxes.read(seen(boxA, 1.0), null, 1.0, 0.02).status)
    }

    @Test
    fun `a box after a weak or missing one is not steady`() {
        assertEquals(ServerBoxStatus.UNSTEADY, ServerBoxes.read(seen(boxA, 1.0), seen(boxA, 0.5, 0.5), 1.0, 0.02).status)
        assertEquals(ServerBoxStatus.UNSTEADY, ServerBoxes.read(seen(boxA, 1.0), seen(null, 0.5), 1.0, 0.02).status)
    }

    @Test
    fun `a box that jumped more than the jitter limit is not steady`() {
        assertEquals(ServerBoxStatus.UNSTEADY, ServerBoxes.read(seen(boxFar, 1.0), seen(boxA, 0.5), 1.0, 0.02).status)
        // The analyzer's tunable decides: a looser limit lets the same jump through.
        assertEquals(ServerBoxStatus.USED, ServerBoxes.read(seen(boxFar, 1.0), seen(boxA, 0.5), 1.0, 0.06).status)
    }

    @Test
    fun `no answer or an answer without a box is unused`() {
        assertEquals(ServerBoxStatus.UNUSED, ServerBoxes.read(null, null, 1.0, 0.02).status)
        assertEquals(ServerBoxStatus.UNUSED, ServerBoxes.read(seen(null, 1.0), seen(boxA, 0.5), 1.0, 0.02).status)
    }
}
