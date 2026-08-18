package com.deepidv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

// `static` locals rather than the dynamic kind: the tokens never change during a
// composition, so there is nothing to gain from tracking reads — and plenty to
// lose in recomposition scope bookkeeping on every screen.

/** The active colour tokens. */
internal val LocalDeepIDVColors = staticCompositionLocalOf { DeepIDVColors.Brand }

/** The active typography tokens. */
internal val LocalDeepIDVTypography = staticCompositionLocalOf { DeepIDVTypography.Brand }

/** The active spacing tokens. */
internal val LocalDeepIDVSpacing = staticCompositionLocalOf { DeepIDVSpacing.Brand }

/**
 * Installs the deepidv tokens for [content].
 *
 * Every SDK screen wraps itself in this rather than relying on the host to do
 * it, so a screen dropped into an app with no theme of its own still renders on
 * brand. When the whitelabel story lands, this is the one place that has to
 * start reading a per-org override.
 */
@Composable
internal fun DeepIDVThemeProvider(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalDeepIDVColors provides DeepIDVColors.Brand,
        LocalDeepIDVTypography provides DeepIDVTypography.Brand,
        LocalDeepIDVSpacing provides DeepIDVSpacing.Brand,
        content = content,
    )
}
