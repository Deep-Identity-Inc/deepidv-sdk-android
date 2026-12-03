package com.deepidv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test
    fun `outside an SDK root the public tokens follow the host appearance`() {
        val appearance = DeepIDVAppearance(accentColor = Color(0xFF6200EE), cornerRadius = 8.dp)

        val values = themeValuesOrHost(provided = null, appearance = appearance)

        assertEquals(Color(0xFF6200EE), values.colors.primary)
        assertEquals(8.dp, values.cornerRadius)
        assertEquals(DeepIDVThemeValues.Brand, themeValuesOrHost(null, DeepIDVAppearance()))
    }

    @Test
    fun `inside an SDK root the provided tokens win`() {
        val provided = DeepIDVThemeValues.Brand.applying(DeepIDVAppearance(cornerRadius = 2.dp))

        assertEquals(provided, themeValuesOrHost(provided, DeepIDVAppearance(cornerRadius = 8.dp)))
    }

    @Test
    fun `outside an SDK root dark follows the host scheme then the system`() {
        assertTrue(darkOrHost(null, DeepIDVColorScheme.DARK, systemDark = false))
        assertFalse(darkOrHost(null, DeepIDVColorScheme.LIGHT, systemDark = true))
        assertTrue(darkOrHost(null, null, systemDark = true))
        assertFalse(darkOrHost(false, DeepIDVColorScheme.DARK, systemDark = true))
    }
}
