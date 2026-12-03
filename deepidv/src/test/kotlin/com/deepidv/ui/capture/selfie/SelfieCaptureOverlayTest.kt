package com.deepidv.ui.capture.selfie

import com.deepidv.R
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.components.kit.ProgressTone
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.selfie.selfieInstruction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SelfieCaptureOverlayTest {

    private val instruction = UiText.Res(R.string.deepidv_the_photo_will_be_taken_automatically)

    private fun copy(title: Int, subtitle: Int) = CaptureCopy(UiText.Res(title), UiText.Res(subtitle))

    private val every: List<SelfieGuidance?> = listOf(null) + SelfieGuidance.entries

    // iOS: theSelfieWordsAndColorFollowTheFraming
    @Test
    fun `the selfie words and colour follow the framing`() {
        every.forEach { guidance ->
            assertNotNull(selfieCopy(guidance, captured = false, instruction = instruction).title)
        }
        assertEquals(ProgressTone.WARNING, selfieTone(SelfieGuidance.MULTIPLE_FACES, captured = false))
        assertEquals(ProgressTone.SUCCESS, selfieTone(SelfieGuidance.HOLD_STEADY, captured = false))
        assertEquals(ProgressTone.SUCCESS, selfieTone(SelfieGuidance.NO_FACE, captured = true))
        assertEquals(
            UiText.Res(R.string.deepidv_got_it_exclaim),
            selfieCopy(SelfieGuidance.HOLD_STEADY, captured = true, instruction = instruction).title,
        )
    }

    @Test
    fun `every hint has its iOS words`() {
        val expected: Map<SelfieGuidance, CaptureCopy> = mapOf(
            SelfieGuidance.NO_FACE to CaptureCopy(UiText.Res(R.string.deepidv_position_your_face_in_the_oval), instruction),
            SelfieGuidance.MULTIPLE_FACES to
                copy(R.string.deepidv_only_your_face_please, R.string.deepidv_make_sure_no_one_else_is_in_view),
            SelfieGuidance.MOVE_CLOSER to
                copy(R.string.deepidv_move_a_little_closer, R.string.deepidv_your_face_should_fill_the_oval),
            SelfieGuidance.CENTER_FACE to
                copy(R.string.deepidv_center_your_face_in_the_oval, R.string.deepidv_look_straight_at_the_screen),
            SelfieGuidance.HOLD_STEADY to
                copy(R.string.deepidv_hold_still_ellipsis, R.string.deepidv_taking_the_photo),
        )
        SelfieGuidance.entries.forEach { guidance ->
            assertEquals(expected.getValue(guidance), selfieCopy(guidance, captured = false, instruction = instruction))
        }
        assertEquals(
            CaptureCopy(UiText.Res(R.string.deepidv_position_your_face_in_the_oval), instruction),
            selfieCopy(null, captured = false, instruction = instruction),
        )
        // Captured wins over any framing.
        every.forEach { guidance ->
            assertEquals(
                copy(R.string.deepidv_got_it_exclaim, R.string.deepidv_your_selfie_was_taken),
                selfieCopy(guidance, captured = true, instruction = instruction),
            )
        }

        val tones: Map<SelfieGuidance?, ProgressTone> = mapOf(
            null to ProgressTone.IDLE,
            SelfieGuidance.NO_FACE to ProgressTone.IDLE,
            SelfieGuidance.MOVE_CLOSER to ProgressTone.ACTIVE,
            SelfieGuidance.CENTER_FACE to ProgressTone.ACTIVE,
            SelfieGuidance.MULTIPLE_FACES to ProgressTone.WARNING,
            SelfieGuidance.HOLD_STEADY to ProgressTone.SUCCESS,
        )
        tones.forEach { (guidance, tone) -> assertEquals(tone, selfieTone(guidance, captured = false)) }
        every.forEach { guidance -> assertEquals(ProgressTone.SUCCESS, selfieTone(guidance, captured = true)) }
    }

    @Test
    fun `the instruction is the waiting subtitle`() {
        val frontOnly = UiText.Res(R.string.deepidv_look_straight_at_the_camera)
        assertEquals(frontOnly, selfieCopy(null, captured = false, instruction = frontOnly).subtitle)
        assertEquals(frontOnly, selfieCopy(SelfieGuidance.NO_FACE, captured = false, instruction = frontOnly).subtitle)
        assertEquals(instruction, selfieCopy(null, captured = false, instruction = instruction).subtitle)
    }

    @Test
    fun `only a front-photo-only step asks to look straight at the camera`() {
        assertEquals(UiText.Res(R.string.deepidv_look_straight_at_the_camera), selfieInstruction(faceFrontPhotoOnly = true))
        listOf(false, null).forEach { setting ->
            assertEquals(
                UiText.Res(R.string.deepidv_the_photo_will_be_taken_automatically),
                selfieInstruction(faceFrontPhotoOnly = setting),
            )
        }
    }
}
