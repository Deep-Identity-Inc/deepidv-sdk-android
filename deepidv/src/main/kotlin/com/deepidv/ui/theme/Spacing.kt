package com.deepidv.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Spacing on an 8dp base, with [xs] as the 4dp half-step.
 *
 * Named steps rather than raw numbers so padding stays consistent between
 * screens and there is one place to change the rhythm.
 */
@Immutable
internal data class DeepIDVSpacing(
    val xs: Dp,
    val sm: Dp,
    val md: Dp,
    val lg: Dp,
    val xl: Dp,
) {
    companion object {
        /** The deepidv spacing scale. */
        val Brand: DeepIDVSpacing = DeepIDVSpacing(
            xs = 4.dp,
            sm = 8.dp,
            md = 16.dp,
            lg = 24.dp,
            xl = 32.dp,
        )
    }
}
