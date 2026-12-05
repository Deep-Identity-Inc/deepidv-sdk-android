package com.deepidv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Port of iOS `AppearanceTests`, plus the Android-only edges: Compose `Color`
// and `Dp` carry "unspecified" sentinels and wide-gamut colour spaces that
// SwiftUI's optionals and `UIColor` never expose.
class DeepIDVAppearanceTest {

    private val brand = DeepIDVThemeValues.Brand

    @Test
    fun `an empty appearance keeps the brand theme`() {
        assertEquals(brand, brand.applying(DeepIDVAppearance()))
    }

    @Test
    fun `the appearance lays its choices over the theme`() {
        val indigo = Color(0xFF5856D6)
        val mint = Color(0xFF00C7BE)
        val orange = Color(0xFFFF9500)
        val pink = Color(0xFFFF2D55)

        val t = brand.applying(
            DeepIDVAppearance(indigo, mint, orange, pink, FontFamily.Serif, FontFamily.Cursive, 6.dp),
        )

        assertEquals(indigo, t.colors.primary)
        assertEquals(mint, t.colors.success)
        assertEquals(orange, t.colors.warning)
        assertEquals(pink, t.colors.error)
        assertEquals(FontFamily.Serif, t.typography.bodyFamily)
        assertEquals(FontFamily.Serif, t.typography.buttonFamily)
        assertEquals(FontFamily.Cursive, t.typography.headingFamily)
        assertEquals(6.dp, t.buttonRadius)
        assertEquals(10.dp, t.cardRadius)
        // Untouched: the greys.
        assertEquals(brand.colors.grey, t.colors.grey)
    }

    @Test
    fun `square buttons make square cards and no radius goes negative`() {
        assertEquals(0.dp, brand.applying(DeepIDVAppearance(cornerRadius = 0.dp)).cardRadius)
        assertEquals(0.dp, brand.applying(DeepIDVAppearance(cornerRadius = (-4).dp)).buttonRadius)
        assertEquals(14.dp, brand.buttonRadius)
        assertEquals(18.dp, brand.cardRadius)
    }

    @Test
    fun `unusable radii fall back or clamp`() {
        assertEquals(14.dp, brand.applying(DeepIDVAppearance(cornerRadius = Dp.Unspecified)).buttonRadius)
        assertEquals(14.dp, brand.applying(DeepIDVAppearance(cornerRadius = Dp(Float.NaN))).buttonRadius)
        assertEquals(14.dp, brand.applying(DeepIDVAppearance(cornerRadius = Dp.Infinity)).buttonRadius)
    }

    @Test
    fun `text on a colour is whichever of black or white reads better`() {
        assertTrue(prefersDarkText(Color(0xFFFFD60A))) // yellow
        assertTrue(prefersDarkText(Color.White))
        assertFalse(prefersDarkText(Color(0xFF0781DF))) // the deepidv blue
        assertFalse(prefersDarkText(Color(0xFF5856D6))) // indigo
        assertFalse(prefersDarkText(Color(0xFF1C252E)))
        assertFalse(prefersDarkText(Color.Black))
        assertEquals(Color.Black, readableText(Color(0xFFFFD60A)))
        assertEquals(Color.White, readableText(Color(0xFF0781DF)))
    }

    @Test
    fun `only a colour the host sets gets its text recoloured`() {
        // The brand default keeps white on every colour, as designed.
        assertEquals(Color.White, brand.colors.onPrimary)
        assertEquals(Color.White, brand.colors.onSuccess)
        assertEquals(Color.White, brand.colors.onWarning)

        val t = brand.applying(DeepIDVAppearance(accentColor = Color(0xFFFFD60A)))

        assertEquals(Color.Black, t.colors.onPrimary)
        assertEquals(Color.White, t.colors.onSuccess)
    }

    @Test
    fun `unspecified and wide gamut colours are handled`() {
        assertEquals(brand, brand.applying(DeepIDVAppearance(accentColor = Color.Unspecified)))
        assertEquals(
            brand,
            brand.applying(
                DeepIDVAppearance(
                    successColor = Color.Unspecified,
                    warningColor = Color.Unspecified,
                    errorColor = Color.Unspecified,
                ),
            ),
        )
        assertTrue(prefersDarkText(Color(1f, 0.84f, 0.04f, 1f, ColorSpaces.DisplayP3)))
        assertFalse(prefersDarkText(Color(0xFF0781DF).copy(alpha = 0.3f))) // alpha ignored, as iOS
    }
}
