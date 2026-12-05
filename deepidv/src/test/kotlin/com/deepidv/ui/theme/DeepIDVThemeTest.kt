package com.deepidv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals

// iOS `ThemeTests` also pins its hex parser (`rgbaComponents(hex:)`: six and
// eight digits, optional `#`, malformed → opaque black). Those cases are N/A
// here: Android tokens are ARGB literals and `DeepIDVAppearance` takes a
// Compose `Color`, so there is no hex string to parse anywhere in the SDK.
class DeepIDVThemeTest {

    @Test
    fun `brand colours match the palette`() {
        val colors = DeepIDVColors.Brand

        assertEquals(Color(0xFF0781DF), colors.primary)
        assertEquals(Color(0xFF8E33FF), colors.secondary)
        assertEquals(Color(0xFF22C55E), colors.success)
        assertEquals(Color(0xFFFFAB00), colors.warning)
        assertEquals(Color(0xFFFF5630), colors.error)
    }

    @Test
    fun `the grey ramp has all ten steps`() {
        val grey = DeepIDVColors.Brand.grey

        assertEquals(Color(0xFFFCFDFD), grey.s50)
        assertEquals(Color(0xFFF9FAFB), grey.s100)
        assertEquals(Color(0xFFF4F6F8), grey.s200)
        assertEquals(Color(0xFFDFE3E8), grey.s300)
        assertEquals(Color(0xFFC4CDD5), grey.s400)
        assertEquals(Color(0xFF919EAB), grey.s500)
        assertEquals(Color(0xFF637381), grey.s600)
        assertEquals(Color(0xFF454F5B), grey.s700)
        assertEquals(Color(0xFF1C252E), grey.s800)
        assertEquals(Color(0xFF141A21), grey.s900)
    }

    @Test
    fun `every colour is fully opaque`() {
        val colors = DeepIDVColors.Brand
        val all = listOf(
            colors.primary, colors.secondary, colors.success, colors.warning, colors.error,
            colors.grey.s50, colors.grey.s100, colors.grey.s200, colors.grey.s300,
            colors.grey.s400, colors.grey.s500, colors.grey.s600, colors.grey.s700,
            colors.grey.s800, colors.grey.s900,
        )

        all.forEach { assertEquals(1f, it.alpha) }
    }

    @Test
    fun `spacing follows the eight point scale`() {
        val spacing = DeepIDVSpacing.Brand

        assertEquals(4.dp, spacing.xs)
        assertEquals(8.dp, spacing.sm)
        assertEquals(16.dp, spacing.md)
        assertEquals(24.dp, spacing.lg)
        assertEquals(32.dp, spacing.xl)
    }

    @Test
    fun `text roles carry their default sizes`() {
        val typography = DeepIDVTypography.Brand

        assertEquals(16.sp, typography.body().fontSize)
        assertEquals(24.sp, typography.heading().fontSize)
        assertEquals(14.sp, typography.button().fontSize)
    }

    @Test
    fun `an explicit size overrides the default`() {
        val typography = DeepIDVTypography.Brand

        assertEquals(20.sp, typography.body(20.sp).fontSize)
        assertEquals(32.sp, typography.heading(32.sp).fontSize)
        assertEquals(12.sp, typography.button(12.sp).fontSize)
    }

    @Test
    fun `brand fonts fall back to the platform default until they are bundled`() {
        val typography = DeepIDVTypography.Brand

        assertEquals(FontFamily.Default, typography.bodyFamily)
        assertEquals(FontFamily.Default, typography.headingFamily)
        assertEquals(FontFamily.Default, typography.buttonFamily)
        assertEquals(FontFamily.Default, typography.body().fontFamily)
        assertEquals(FontFamily.Default, typography.heading().fontFamily)
        assertEquals(FontFamily.Default, typography.button().fontFamily)
    }
}
