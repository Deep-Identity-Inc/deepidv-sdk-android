package com.deepidv.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Font tokens for the three text roles the SDK renders.
 *
 * The families are named seams. The brand faces (WF Visual Sans for body and
 * headings, Geist for buttons) are not bundled yet, so all three resolve to the
 * platform default — stated outright rather than referencing a font file that
 * would fail to load at render time.
 */
@Immutable
internal data class DeepIDVTypography(
    val bodyFamily: FontFamily = FontFamily.Default,
    val headingFamily: FontFamily = FontFamily.Default,
    val buttonFamily: FontFamily = FontFamily.Default,
) {
    /** Body copy. */
    fun body(size: TextUnit = 16.sp): TextStyle =
        TextStyle(fontFamily = bodyFamily, fontSize = size)

    /** Headings. */
    fun heading(size: TextUnit = 24.sp): TextStyle =
        TextStyle(fontFamily = headingFamily, fontSize = size)

    /** Button labels. */
    fun button(size: TextUnit = 14.sp): TextStyle =
        TextStyle(fontFamily = buttonFamily, fontSize = size)

    companion object {
        /** The deepidv typography set. */
        val Brand: DeepIDVTypography = DeepIDVTypography()
    }
}
