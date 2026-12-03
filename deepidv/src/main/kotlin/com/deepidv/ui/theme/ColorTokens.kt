package com.deepidv.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The semantic colours SDK screens draw with.
 *
 * These are the only colours SDK composables may use — an inline literal in a
 * screen is a bug, because it is the one thing a future whitelabel theme could
 * not restyle.
 */
@Immutable
internal data class DeepIDVColors(
    val primary: Color,
    val secondary: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val grey: GreyScale,
    /** Text and icons on [primary], such as button labels. */
    val onPrimary: Color = Color.White,
    /** Ticks and icons on [success]. */
    val onSuccess: Color = Color.White,
    /** Icons on [warning]. */
    val onWarning: Color = Color.White,
) {
    companion object {
        /** The fixed deepidv brand palette. */
        val Brand: DeepIDVColors = DeepIDVColors(
            primary = Color(0xFF0781DF),
            secondary = Color(0xFF8E33FF),
            success = Color(0xFF22C55E),
            warning = Color(0xFFFFAB00),
            error = Color(0xFFFF5630),
            grey = GreyScale.Brand,
        )
    }
}
