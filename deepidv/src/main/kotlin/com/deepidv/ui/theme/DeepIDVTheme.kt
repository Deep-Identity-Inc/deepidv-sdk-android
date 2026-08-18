package com.deepidv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable

/**
 * Reads the active design tokens, the way `MaterialTheme` does.
 *
 * Readable by hosts so a screen placed next to an SDK screen can match it. There
 * is deliberately no setter: the tokens are the fixed deepidv brand, and an
 * override API would be a public contract to honour before there is a whitelabel
 * story to honour it for.
 */
object DeepIDVTheme {

    /** Brand and status colours, plus the grey ramp. */
    val colors: DeepIDVColors
        @Composable @ReadOnlyComposable get() = LocalDeepIDVColors.current

    /** Font families and the three text roles. */
    val typography: DeepIDVTypography
        @Composable @ReadOnlyComposable get() = LocalDeepIDVTypography.current

    /** The 8dp spacing scale. */
    val spacing: DeepIDVSpacing
        @Composable @ReadOnlyComposable get() = LocalDeepIDVSpacing.current
}
