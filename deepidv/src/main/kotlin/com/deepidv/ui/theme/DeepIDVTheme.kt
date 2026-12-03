package com.deepidv.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.Dp

/**
 * Reads the active design tokens, the way `MaterialTheme` does.
 *
 * Readable by hosts so a screen placed next to an SDK screen can match it. To
 * restyle the SDK's screens, wrap them in [ProvideDeepIDVAppearance]; these
 * getters then return the host's choices over the deepidv brand, both inside SDK
 * screens and in the host's own composables under the same
 * [ProvideDeepIDVAppearance]. With no appearance provided they return the brand.
 */
object DeepIDVTheme {

    /** The nearest SDK root's tokens, or the host's appearance over the brand outside one. */
    private val values: DeepIDVThemeValues
        @Composable @ReadOnlyComposable get() =
            themeValuesOrHost(LocalDeepIDVThemeValues.current, LocalDeepIDVAppearance.current)

    /** Brand and status colours, plus the grey ramp. */
    val colors: DeepIDVColors
        @Composable @ReadOnlyComposable get() = values.colors

    /** Font families and the three text roles. */
    val typography: DeepIDVTypography
        @Composable @ReadOnlyComposable get() = values.typography

    /** The 8dp spacing scale. */
    val spacing: DeepIDVSpacing
        @Composable @ReadOnlyComposable get() = values.spacing

    /** The host's corner radius, or the deepidv default. */
    internal val cornerRadius: Dp
        @Composable @ReadOnlyComposable get() = values.cornerRadius

    /** Buttons. */
    internal val buttonRadius: Dp
        @Composable @ReadOnlyComposable get() = values.buttonRadius

    /** Cards, list rows and photos. */
    internal val cardRadius: Dp
        @Composable @ReadOnlyComposable get() = values.cardRadius

    /** Background, text and card colours for the current light or dark appearance. */
    internal val palette: DeepIDVPalette
        @Composable @ReadOnlyComposable get() = DeepIDVPalette.of(colors, isDark)

    /** Whether the screen draws dark: a camera screen, the host's scheme, or the system. */
    internal val isDark: Boolean
        @Composable @ReadOnlyComposable get() =
            darkOrHost(LocalDeepIDVDark.current, LocalDeepIDVAppearance.current.colorScheme, isSystemInDarkTheme())
}
