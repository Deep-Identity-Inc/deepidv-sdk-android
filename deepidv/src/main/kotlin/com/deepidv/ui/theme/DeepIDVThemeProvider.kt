package com.deepidv.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

// `static` locals rather than the dynamic kind: the tokens never change during a
// composition, so there is nothing to gain from tracking reads — and plenty to
// lose in recomposition scope bookkeeping on every screen.

/**
 * The active design tokens: the brand with the host's appearance laid over it.
 * `null` outside an SDK root; [DeepIDVTheme] then derives them from the host's
 * appearance (see [themeValuesOrHost]).
 */
internal val LocalDeepIDVThemeValues: ProvidableCompositionLocal<DeepIDVThemeValues?> =
    staticCompositionLocalOf { null }

/** Whether the nearest SDK root draws dark; `null` outside an SDK root (see [darkOrHost]). */
internal val LocalDeepIDVDark: ProvidableCompositionLocal<Boolean?> = staticCompositionLocalOf { null }

/** Whether an enclosing SDK root forced dark (a camera screen); nested roots stay dark. */
internal val LocalDeepIDVForcedDark: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/**
 * Whether a screen draws dark: always when it [forceDark]s or an enclosing root
 * did ([inheritedForcedDark]), otherwise the host's [scheme], with `null` and
 * [DeepIDVColorScheme.SYSTEM] following [systemDark].
 */
internal fun resolveDark(
    forceDark: Boolean,
    inheritedForcedDark: Boolean,
    scheme: DeepIDVColorScheme?,
    systemDark: Boolean,
): Boolean = when {
    forceDark || inheritedForcedDark -> true
    scheme == DeepIDVColorScheme.DARK -> true
    scheme == DeepIDVColorScheme.LIGHT -> false
    else -> systemDark
}

/**
 * The tokens an SDK root [provided], or, outside any root, the brand with the
 * host's [appearance] laid over it, exactly as a root would compute them.
 */
internal fun themeValuesOrHost(
    provided: DeepIDVThemeValues?,
    appearance: DeepIDVAppearance,
): DeepIDVThemeValues = provided ?: DeepIDVThemeValues.Brand.applying(appearance)

/**
 * The dark flag an SDK root [provided], or, outside any root, the host's
 * [scheme] then [systemDark], as an un-forced root would resolve it.
 */
internal fun darkOrHost(provided: Boolean?, scheme: DeepIDVColorScheme?, systemDark: Boolean): Boolean =
    provided ?: resolveDark(
        forceDark = false,
        inheritedForcedDark = false,
        scheme = scheme,
        systemDark = systemDark,
    )

/**
 * Installs the deepidv tokens for [content]: the brand with the host's
 * [DeepIDVAppearance] over it, in light or dark.
 *
 * Idempotent: it derives everything from the host's appearance and the enclosing
 * root's forced-dark flag rather than resetting to the brand, so a screen nested
 * in another SDK screen keeps the host's choices, and a camera screen's
 * [forceDark] stays in force for anything drawn inside it.
 */
@Composable
internal fun DeepIDVThemeProvider(forceDark: Boolean = false, content: @Composable () -> Unit) {
    val appearance = LocalDeepIDVAppearance.current
    val inheritedForcedDark = LocalDeepIDVForcedDark.current
    val values = remember(appearance) { DeepIDVThemeValues.Brand.applying(appearance) }
    val dark = resolveDark(forceDark, inheritedForcedDark, appearance.colorScheme, isSystemInDarkTheme())

    CompositionLocalProvider(
        LocalDeepIDVThemeValues provides values,
        LocalDeepIDVDark provides dark,
        LocalDeepIDVForcedDark provides (forceDark || inheritedForcedDark),
        content = content,
    )
}
