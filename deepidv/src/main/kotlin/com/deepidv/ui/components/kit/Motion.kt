package com.deepidv.ui.components.kit

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import kotlin.math.PI

private const val PRESSED_SCALE = 0.96f
private const val PRESSED_ALPHA = 0.9f
private const val PRESS_MILLIS = 150

/**
 * Compose stiffness for a SwiftUI `spring(response:dampingFraction:)`.
 * SwiftUI's response is the undamped period, so stiffness = (2π / response)²
 * (unit mass); the damping fraction maps straight to `dampingRatio`.
 */
internal fun springStiffness(response: Double): Float = ((2 * PI / response) * (2 * PI / response)).toFloat()

/**
 * Clickable without a ripple that shrinks a little and dims while pressed,
 * like iOS `Kit.PressStyle`.
 */
internal fun Modifier.pressStyle(onClick: () -> Unit, role: Role = Role.Button): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val spec = tween<Float>(PRESS_MILLIS, easing = EaseOut)
    val scale by animateFloatAsState(if (pressed) PRESSED_SCALE else 1f, spec, label = "pressScale")
    val alpha by animateFloatAsState(if (pressed) PRESSED_ALPHA else 1f, spec, label = "pressAlpha")
    graphicsLayer {
        scaleX = scale
        scaleY = scale
        this.alpha = alpha
    }.clickable(interactionSource = interaction, indication = null, role = role, onClick = onClick)
}

/** This colour with its alpha multiplied by [fraction], as SwiftUI `opacity` does. */
internal fun Color.opacity(fraction: Float): Color = copy(alpha = alpha * fraction)
