package com.deepidv.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The complete set of design tokens SDK views resolve at render time.
 *
 * [Brand] is the deepidv default; a host's [DeepIDVAppearance] is laid over it
 * with [applying]. Views never inline a colour, font, spacing or corner radius,
 * so every screen follows the host's choices.
 */
@Immutable
internal data class DeepIDVThemeValues(
    val colors: DeepIDVColors,
    val typography: DeepIDVTypography,
    val spacing: DeepIDVSpacing,
    /** The corner radius of buttons. */
    val cornerRadius: Dp = 14.dp,
) {
    /** Buttons. */
    val buttonRadius: Dp get() = cornerRadius

    /** Cards, list rows and photos: a little rounder than buttons, square when buttons are. */
    val cardRadius: Dp get() = if (cornerRadius == 0.dp) 0.dp else cornerRadius + 4.dp

    /** This theme with [appearance]'s choices over it. */
    fun applying(appearance: DeepIDVAppearance): DeepIDVThemeValues {
        var colors = colors
        appearance.accentColor.usable()?.let { colors = colors.copy(primary = it, onPrimary = readableText(it)) }
        appearance.successColor.usable()?.let { colors = colors.copy(success = it, onSuccess = readableText(it)) }
        appearance.warningColor.usable()?.let { colors = colors.copy(warning = it, onWarning = readableText(it)) }
        appearance.errorColor.usable()?.let { colors = colors.copy(error = it) }

        var typography = typography
        appearance.fontFamily?.let {
            typography = typography.copy(bodyFamily = it, headingFamily = it, buttonFamily = it)
        }
        appearance.headingFontFamily?.let { typography = typography.copy(headingFamily = it) }

        val radius = appearance.cornerRadius
            ?.takeIf { it.value.isFinite() }
            ?.coerceAtLeast(0.dp)
            ?: cornerRadius

        return copy(colors = colors, typography = typography, cornerRadius = radius)
    }

    companion object {
        /** The fixed deepidv brand theme. */
        val Brand: DeepIDVThemeValues = DeepIDVThemeValues(
            colors = DeepIDVColors.Brand,
            typography = DeepIDVTypography.Brand,
            spacing = DeepIDVSpacing.Brand,
        )
    }
}

/** `null` for an unset colour: `null` itself or [Color.Unspecified]. */
private fun Color?.usable(): Color? = this?.takeIf { it.isSpecified }
