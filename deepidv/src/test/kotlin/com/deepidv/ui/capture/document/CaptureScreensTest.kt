package com.deepidv.ui.capture.document

import com.deepidv.R
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The flip, done and tips screens' pure parts (iOS CaptureScreens).
class CaptureScreensTest {

    private fun assertAngle(expected: Float, actual: Float) =
        assertEquals(expected, actual, absoluteTolerance = 1e-3f)

    @Test
    fun `the card turn holds then turns then holds then turns back`() {
        assertAngle(0f, flipTurnAngle(0.0))
        assertAngle(0f, flipTurnAngle(0.5))
        assertAngle(0f, flipTurnAngle(0.9))
        assertAngle(90f, flipTurnAngle(1.35))
        assertAngle(180f, flipTurnAngle(1.8))
        assertAngle(180f, flipTurnAngle(2.0))
        assertAngle(180f, flipTurnAngle(2.7))
        assertAngle(270f, flipTurnAngle(3.15))
        assertAngle(0f, flipTurnAngle(3.6) % 360f)
        assertAngle(0f, flipTurnAngle(7.2) % 360f)

        var previous = flipTurnAngle(0.9)
        var t = 0.9
        while (t <= 1.8) {
            val angle = flipTurnAngle(t)
            assertTrue(angle >= previous, "the turn went backwards at $t s")
            previous = angle
            t += 0.01
        }
    }

    @Test
    fun `the arrows turn forty degrees a second`() {
        assertAngle(0f, arrowRingAngle(0.0))
        assertAngle(40f, arrowRingAngle(1.0))
        assertAngle(100f, arrowRingAngle(2.5))
        assertAngle(0f, arrowRingAngle(9.0))
        assertAngle(40f, arrowRingAngle(10.0))
    }

    @Test
    fun `the barcode is the same every time`() {
        val bars = barcodeBars(count = 120)
        assertEquals(120, bars.size)
        assertEquals(bars, barcodeBars(count = 120))
        assertTrue(bars.all { it in 0f..1f })
        // iOS's LCG from seed 7: widths 1, 3, 1, 3, 4, 2, 3, 3 pt; the first two and the last skipped.
        assertEquals(listOf(0f, 0f, 0.25f, 0.75f, 1f, 0.5f, 0.75f, 0f), bars.take(8))
    }

    @Test
    fun `the tips are the five iOS tips in order`() {
        assertEquals(
            listOf(
                R.string.deepidv_find_good_light,
                R.string.deepidv_avoid_glare,
                R.string.deepidv_fill_the_frame,
                R.string.deepidv_hold_still,
                R.string.deepidv_still_stuck,
            ),
            HelpTips.map { it.title },
        )
        assertEquals(
            listOf(
                R.string.deepidv_bright_even_light_works_best,
                R.string.deepidv_tilt_your_id_away_from_lamps_and_windows,
                R.string.deepidv_hold_your_id_close_so_its_edges_line_up_with_the_frame,
                R.string.deepidv_the_photo_is_taken_automatically_once_your_id_is_steady,
                R.string.deepidv_after_a_few_seconds_you_can_take_the_photo_yourself,
            ),
            HelpTips.map { it.detail },
        )
    }
}
