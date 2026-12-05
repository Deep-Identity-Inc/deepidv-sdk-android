package com.deepidv.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The neutral ramp, lightest ([s50]) to darkest ([s900]).
 *
 * Ten fixed steps rather than an algorithmic ramp, because these are the exact
 * values the verify app and the iOS SDK use — a generated scale would drift
 * away from them.
 */
@Immutable
internal data class GreyScale(
    val s50: Color,
    val s100: Color,
    val s200: Color,
    val s300: Color,
    val s400: Color,
    val s500: Color,
    val s600: Color,
    val s700: Color,
    val s800: Color,
    val s900: Color,
) {
    companion object {
        /** The deepidv grey ramp. */
        val Brand: GreyScale = GreyScale(
            s50 = Color(0xFFFCFDFD),
            s100 = Color(0xFFF9FAFB),
            s200 = Color(0xFFF4F6F8),
            s300 = Color(0xFFDFE3E8),
            s400 = Color(0xFFC4CDD5),
            s500 = Color(0xFF919EAB),
            s600 = Color(0xFF637381),
            s700 = Color(0xFF454F5B),
            s800 = Color(0xFF1C252E),
            s900 = Color(0xFF141A21),
        )
    }
}
