package com.deepidv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.Dp

/**
 * Reads the active design tokens, the way `MaterialTheme` does.
 *
 * Readable by hosts so a screen placed next to an SDK screen can match it. To
 * restyle the SDK's screens, wrap them in [ProvideDeepIDVAppearance]; these
 * getters then return the host's choices over the deepidv brand.
 */
object DeepIDVTheme {

    /** Brand and status colours, plus the grey ramp. */
    val colors: DeepIDVColors
        @Composable @ReadOnlyComposable get() = LocalDeepIDVThemeValues.current.colors

    /** Font families and the three text roles. */
    val typography: DeepIDVTypography
        @Composable @ReadOnlyComposable get() = LocalDeepIDVThemeValues.current.typography

    /** The 8dp spacing scale. */
    val spacing: DeepIDVSpacing
        @Composable @ReadOnlyComposable get() = LocalDeepIDVThemeValues.current.spacing

    /** The host's corner radius, or the deepidv default. */
    internal val cornerRadius: Dp
        @Composable @ReadOnlyComposable get() = LocalDeepIDVThemeValues.current.cornerRadius

    /** Buttons. */
    internal val buttonRadius: Dp
        @Composable @ReadOnlyComposable get() = LocalDeepIDVThemeValues.current.buttonRadius

    /** Cards, list rows and photos. */
    internal val cardRadius: Dp
        @Composable @ReadOnlyComposable get() = LocalDeepIDVThemeValues.current.cardRadius

    /** Background, text and card colours for the current light or dark appearance. */
    internal val palette: DeepIDVPalette
        @Composable @ReadOnlyComposable get() = DeepIDVPalette.of(colors, isDark)

    /** Whether the screen draws dark: a camera screen, the host's scheme, or the system. */
    internal val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalDeepIDVDark.current
}
