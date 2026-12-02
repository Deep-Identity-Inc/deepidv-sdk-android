package com.deepidv.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * A screen's colours for the current appearance. The camera screens are always
 * dark; everything else follows the host's [DeepIDVColorScheme] or the system.
 */
@Immutable
internal data class DeepIDVPalette(
    val background: Color,
    val text: Color,
    val secondaryText: Color,
    val card: Color,
    val cardLine: Color,
) {
    companion object {
        /** The palette [colors] give in light or [dark] appearance. */
        fun of(colors: DeepIDVColors, dark: Boolean): DeepIDVPalette {
            val g = colors.grey
            return if (dark) {
                DeepIDVPalette(background = g.s900, text = g.s50, secondaryText = g.s400, card = g.s800, cardLine = g.s700)
            } else {
                DeepIDVPalette(background = g.s50, text = g.s900, secondaryText = g.s600, card = Color.White, cardLine = g.s300)
            }
        }
    }
}
