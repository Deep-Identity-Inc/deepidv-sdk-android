package com.deepidv.ui.theme

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThemeResolutionTest {

    @Test
    fun `the scheme follows the appearance then the system`() {
        assertTrue(resolveDark(false, false, DeepIDVColorScheme.DARK, systemDark = false))
        assertFalse(resolveDark(false, false, DeepIDVColorScheme.LIGHT, systemDark = true))
        assertTrue(resolveDark(false, false, DeepIDVColorScheme.SYSTEM, systemDark = true))
        assertTrue(resolveDark(false, false, null, systemDark = true))
    }

    @Test
    fun `camera screens are always dark`() =
        assertTrue(resolveDark(true, false, DeepIDVColorScheme.LIGHT, false))

    @Test
    fun `forced dark is sticky for nested roots`() =
        assertTrue(resolveDark(false, true, DeepIDVColorScheme.LIGHT, false))
}
