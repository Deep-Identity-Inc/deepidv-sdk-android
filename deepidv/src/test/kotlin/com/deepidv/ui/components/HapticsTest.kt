package com.deepidv.ui.components

import android.view.HapticFeedbackConstants
import kotlin.test.Test
import kotlin.test.assertEquals

class HapticsTest {
    @Test
    fun `ios notification haptics map to confirm and reject`() {
        assertEquals(HapticFeedbackConstants.CONFIRM, hapticFeedbackConstant(DeepIDVHaptic.SUCCESS, 30))
        assertEquals(HapticFeedbackConstants.REJECT, hapticFeedbackConstant(DeepIDVHaptic.WARNING, 34))
        assertEquals(HapticFeedbackConstants.REJECT, hapticFeedbackConstant(DeepIDVHaptic.ERROR, 36))
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, hapticFeedbackConstant(DeepIDVHaptic.SOFT, 24))
    }

    @Test
    fun `older devices fall back to constants they have`() {
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, hapticFeedbackConstant(DeepIDVHaptic.SUCCESS, 29))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, hapticFeedbackConstant(DeepIDVHaptic.WARNING, 24))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, hapticFeedbackConstant(DeepIDVHaptic.ERROR, 29))
    }

    @Test
    fun `warning and error switch to reject at API 30 exactly`() {
        for (haptic in listOf(DeepIDVHaptic.WARNING, DeepIDVHaptic.ERROR)) {
            assertEquals(HapticFeedbackConstants.LONG_PRESS, hapticFeedbackConstant(haptic, 29), haptic.name)
            assertEquals(HapticFeedbackConstants.REJECT, hapticFeedbackConstant(haptic, 30), haptic.name)
        }
    }
}
