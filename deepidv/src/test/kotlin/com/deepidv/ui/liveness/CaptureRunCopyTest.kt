package com.deepidv.ui.liveness

import com.deepidv.ChallengeType
import com.deepidv.R
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.components.kit.ProgressTone
import com.deepidv.ui.localization.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CaptureRunCopyTest {

    private val movement = ChallengeType.FACE_MOVEMENT
    private val light = ChallengeType.FACE_MOVEMENT_AND_LIGHT

    private fun copy(title: Int, subtitle: Int) = CaptureCopy(UiText.Res(title), UiText.Res(subtitle))

    // iOS: theLivenessWordsFollowTheCheck
    @Test
    fun `the liveness words follow the check`() {
        // The light check is announced before it starts.
        assertEquals(
            UiText.Res(R.string.deepidv_then_hold_still_while_the_screen_flashes_colors),
            captureCopy(light, centered = false, tooClose = false, flashing = false).subtitle,
        )
        assertEquals(
            UiText.Res(R.string.deepidv_move_back_a_little),
            captureCopy(movement, centered = false, tooClose = true, flashing = false).title,
        )
        assertEquals(
            UiText.Res(R.string.deepidv_slowly_move_closer),
            captureCopy(movement, centered = true, tooClose = false, flashing = false).title,
        )
        assertEquals(
            UiText.Res(R.string.deepidv_hold_still),
            captureCopy(light, centered = true, tooClose = false, flashing = true).title,
        )
        assertEquals(ProgressTone.IDLE, captureTone(centered = false, tooClose = false, flashing = false))
        assertEquals(ProgressTone.WARNING, captureTone(centered = false, tooClose = true, flashing = false))
        assertEquals(ProgressTone.SUCCESS, captureTone(centered = true, tooClose = false, flashing = false))
        assertEquals(ProgressTone.SUCCESS, captureTone(centered = false, tooClose = false, flashing = true))
    }

    @Test
    fun `every row of the table`() {
        val flashing = copy(R.string.deepidv_hold_still, R.string.deepidv_keep_looking_at_the_screen)
        for (challenge in ChallengeType.entries) {
            for (centered in listOf(false, true)) {
                for (tooClose in listOf(false, true)) {
                    assertEquals(flashing, captureCopy(challenge, centered, tooClose, flashing = true))
                }
            }
        }
        assertEquals(
            copy(R.string.deepidv_slowly_move_closer, R.string.deepidv_keep_your_face_inside_the_oval),
            captureCopy(movement, centered = true, tooClose = true, flashing = false),
        )
        assertEquals(
            copy(R.string.deepidv_hold_still, R.string.deepidv_the_screen_will_flash_a_few_colors),
            captureCopy(light, centered = true, tooClose = false, flashing = false),
        )
        val back = copy(R.string.deepidv_move_back_a_little, R.string.deepidv_your_whole_face_should_fit_in_the_oval)
        assertEquals(back, captureCopy(movement, centered = false, tooClose = true, flashing = false))
        assertEquals(back, captureCopy(light, centered = false, tooClose = true, flashing = false))
        assertEquals(
            copy(R.string.deepidv_position_your_face_in_the_oval, R.string.deepidv_look_straight_at_the_screen),
            captureCopy(movement, centered = false, tooClose = false, flashing = false),
        )
        assertEquals(
            copy(
                R.string.deepidv_position_your_face_in_the_oval,
                R.string.deepidv_then_hold_still_while_the_screen_flashes_colors,
            ),
            captureCopy(light, centered = false, tooClose = false, flashing = false),
        )
    }

    @Test
    fun `flashing beats too close`() {
        val words = captureCopy(light, centered = false, tooClose = true, flashing = true)
        assertEquals(UiText.Res(R.string.deepidv_hold_still), words.title)
        assertEquals(UiText.Res(R.string.deepidv_keep_looking_at_the_screen), words.subtitle)
        assertEquals(ProgressTone.SUCCESS, captureTone(centered = false, tooClose = true, flashing = true))
    }

    @Test
    fun `the run is shown while started, and a finished run is never restarted`() {
        assertTrue(captureRunShown(started = true, delivered = false))
        assertFalse(captureRunShown(started = false, delivered = false))
        // Delivered: kept on screen, so coming back from the background does not run it again.
        assertTrue(captureRunShown(started = false, delivered = true))
        assertTrue(captureRunShown(started = true, delivered = true))
    }
}
