package com.deepidv.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.isUnspecified
import kotlin.math.pow

/**
 * Whether text on [background] should be dark: white falls short of the 3:1
 * contrast bold text needs (WCAG), which is a relative luminance over 0.3.
 * Mid-tone brand colours keep white text, as designers mostly choose.
 *
 * The iOS formula, verbatim (0.03928 linearisation threshold) rather than
 * Compose `luminance()`, so both platforms flip at the same colour. The colour
 * is converted to sRGB first, so a Display-P3 accent is judged as it shows;
 * alpha is ignored, as on iOS. An unspecified colour keeps white text.
 */
internal fun prefersDarkText(background: Color): Boolean {
    if (background.isUnspecified) return false
    val c = background.convert(ColorSpaces.Srgb)
    fun linear(v: Float) = if (v <= 0.03928f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    val luminance = 0.2126f * linear(c.red) + 0.7152f * linear(c.green) + 0.0722f * linear(c.blue)
    // White's contrast 1.05 / (L + 0.05) drops under 3 above L = 0.3.
    return luminance > 0.3f
}

/** White, or black on a colour too light for white to read. */
internal fun readableText(background: Color): Color =
    if (prefersDarkText(background)) Color.Black else Color.White
