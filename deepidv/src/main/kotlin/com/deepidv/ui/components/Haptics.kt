package com.deepidv.ui.components

import android.annotation.SuppressLint
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/** iOS: document or selfie captured is SUCCESS, a capture problem is WARNING, completion appearing is SOFT. */
internal enum class DeepIDVHaptic { SUCCESS, WARNING, ERROR, SOFT }

/** CONFIRM and REJECT are API 30; older devices get the closest constant they have. */
@SuppressLint("InlinedApi") // guarded by sdkInt; a parameter (not SDK_INT) so tests can vary it
internal fun hapticFeedbackConstant(haptic: DeepIDVHaptic, sdkInt: Int): Int = when (haptic) {
    DeepIDVHaptic.SUCCESS ->
        if (sdkInt >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
    DeepIDVHaptic.WARNING, DeepIDVHaptic.ERROR ->
        if (sdkInt >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
    DeepIDVHaptic.SOFT -> HapticFeedbackConstants.CONTEXT_CLICK
}

@Composable
internal fun rememberHaptics(): (DeepIDVHaptic) -> Unit {
    val view = LocalView.current
    return remember(view) {
        { haptic -> view.performHapticFeedback(hapticFeedbackConstant(haptic, Build.VERSION.SDK_INT)) }
    }
}
