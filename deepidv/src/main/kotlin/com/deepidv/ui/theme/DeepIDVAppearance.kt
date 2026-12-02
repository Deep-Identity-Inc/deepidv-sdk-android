package com.deepidv.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp

/**
 * Your brand on the SDK's screens: an accent colour, status colours, fonts,
 * corner radius and light or dark appearance. Anything left `null` keeps the
 * deepidv default; so does [Color.Unspecified] or an unspecified [Dp].
 *
 * Fonts are your app's own [FontFamily]; include the 500 and 600 weights, which
 * the SDK's buttons and titles use, or the platform synthesises them. Text on a
 * coloured background turns black or white, whichever reads better on it.
 *
 * @property accentColor Buttons, progress, and the frame while a document or
 *   face lines up.
 * @property successColor Ticks, the frame once it is ready, and the liveness ring.
 * @property warningColor Something needs the user: the wrong document, an
 *   upside-down card.
 * @property errorColor Something can't be used, such as a health card.
 * @property fontFamily The font family for all text.
 * @property headingFontFamily The font family for titles, over [fontFamily].
 * @property cornerRadius The corner radius of buttons; cards round a little more.
 *   `0.dp` gives square corners and a negative value counts as `0.dp`. The
 *   document frame keeps its ID-card shape.
 * @property colorScheme Light or dark for the screens outside the camera; `null`
 *   follows the system, as [DeepIDVColorScheme.SYSTEM] does. The camera screens
 *   are always dark.
 */
@Immutable
public data class DeepIDVAppearance(
    val accentColor: Color? = null,
    val successColor: Color? = null,
    val warningColor: Color? = null,
    val errorColor: Color? = null,
    val fontFamily: FontFamily? = null,
    val headingFontFamily: FontFamily? = null,
    val cornerRadius: Dp? = null,
    val colorScheme: DeepIDVColorScheme? = null,
)

/** Light or dark for the SDK screens outside the camera. */
public enum class DeepIDVColorScheme {
    /** Follow the device's dark-theme setting. */
    SYSTEM,

    /** Always light. */
    LIGHT,

    /** Always dark. */
    DARK,
}

/** The host's appearance, as the nearest [ProvideDeepIDVAppearance] set it. */
internal val LocalDeepIDVAppearance = staticCompositionLocalOf { DeepIDVAppearance() }

/**
 * Restyles every SDK screen inside [content] with [appearance]: your accent,
 * status colours, fonts, corner radius and light or dark scheme. The Compose
 * counterpart of the iOS SDK's `.deepIDVAppearance(_:)` modifier.
 *
 * ```
 * ProvideDeepIDVAppearance(
 *     DeepIDVAppearance(
 *         accentColor = Color(0xFF6200EE),
 *         cornerRadius = 8.dp,
 *         colorScheme = DeepIDVColorScheme.LIGHT,
 *     ),
 * ) {
 *     DeepIDVWorkflowScreen(client, sessionId = sessionId, onResult = onResult)
 * }
 * ```
 *
 * The innermost call wins; there is no merging with an outer one.
 */
@Composable
public fun ProvideDeepIDVAppearance(appearance: DeepIDVAppearance, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDeepIDVAppearance provides appearance, content = content)
}
