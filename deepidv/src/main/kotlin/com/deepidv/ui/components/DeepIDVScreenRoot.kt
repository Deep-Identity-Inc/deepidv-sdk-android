package com.deepidv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.deepidv.DeepIDVLanguage
import com.deepidv.ui.localization.LocalizedDeepIDVContent
import com.deepidv.ui.theme.DeepIDVThemeProvider

/**
 * The root every SDK screen draws inside: SDK strings in the effective
 * [language] (else the enclosing root's, else the device's), left-to-right
 * layout, and the theme with the host's appearance, dark when [forceDark] or
 * an enclosing root forced it.
 *
 * Nesting is safe: an inner root keeps the outer language, appearance and
 * forced dark unless it states its own.
 */
@Composable
internal fun DeepIDVScreenRoot(
    language: DeepIDVLanguage? = null,
    forceDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    LocalizedDeepIDVContent(language) {
        // All three SDK languages are left-to-right; an English fallback on an
        // RTL device must not be mirrored.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            DeepIDVThemeProvider(forceDark, content)
        }
    }
}
