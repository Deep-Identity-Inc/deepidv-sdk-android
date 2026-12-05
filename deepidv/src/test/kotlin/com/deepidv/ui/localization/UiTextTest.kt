package com.deepidv.ui.localization

import com.deepidv.DeepIDVLanguage
import com.deepidv.R
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UiTextTest {
    @Test fun `stripped translations are detected only for es and fr`() {
        assertTrue(localeLooksStripped(DeepIDVLanguage.FRENCH, "Try again"))
        assertFalse(localeLooksStripped(DeepIDVLanguage.FRENCH, "Réessayer"))
        assertFalse(localeLooksStripped(DeepIDVLanguage.ENGLISH, "Try again"))
    }

    @Test fun `ui text is a value`() {
        assertEquals(UiText.Res(R.string.deepidv_try_again), UiText.Res(R.string.deepidv_try_again))
        assertEquals(listOf<Any>(3), UiText.Plural(R.plurals.deepidv_attempts_left, 3).args)
    }
}
