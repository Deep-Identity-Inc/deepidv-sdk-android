package com.deepidv.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

// Port of iOS `Kit.Palette`: the screen colours outside the camera, by scheme.
class DeepIDVPaletteTest {

    private val g = DeepIDVColors.Brand.grey

    @Test
    fun `light palette`() {
        assertEquals(
            DeepIDVPalette(background = g.s50, text = g.s900, secondaryText = g.s600, card = Color.White, cardLine = g.s300),
            DeepIDVPalette.of(DeepIDVColors.Brand, dark = false),
        )
    }

    @Test
    fun `dark palette`() {
        assertEquals(
            DeepIDVPalette(background = g.s900, text = g.s50, secondaryText = g.s400, card = g.s800, cardLine = g.s700),
            DeepIDVPalette.of(DeepIDVColors.Brand, dark = true),
        )
    }
}
