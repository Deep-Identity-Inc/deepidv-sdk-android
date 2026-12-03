package com.deepidv.ui.capture.layout

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.kit.opacity
import com.deepidv.ui.components.kit.tickPoints
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.theme.DeepIDVTheme

/*
 * The capture chrome shared by the face screens (selfie, liveness) and the
 * document camera: iOS `CaptureLayout`'s round button, check badge and surround.
 *
 * The surround is the iOS `Black@0.55` scrim alone. iOS also frosts the camera
 * behind it with `.ultraThinMaterial`; Compose cannot blur the `PreviewView`
 * underneath, so that layer is dropped here and on the round button.
 */

/** What a capture screen says: a title and an optional line under it. */
internal data class CaptureCopy(val title: UiText, val subtitle: UiText?)

private val RoundButtonSize = 46.dp
private val RoundButtonTarget = 48.dp
private val RoundButtonIcon = 17.dp
private val RoundButtonBorder = 1.dp
private const val ROUND_BUTTON_FILL_OPACITY = 0.45f
private const val ROUND_BUTTON_BORDER_OPACITY = 0.18f

private const val PRESSED_SCALE = 0.92f
private const val PRESS_MILLIS = 150

private const val CHECK_TICK_WIDTH = 0.42f
private const val CHECK_TICK_HEIGHT = 0.32f
private const val CHECK_GLOW_OPACITY = 0.45f
private val CheckGlowRadius = 10.dp
private val CheckGlowOffset = DpOffset(0.dp, 3.dp)

/** The scrim's default colour: iOS `Black@0.55`. */
internal val CaptureScrimColor = Color.Black.copy(alpha = 0.55f)

/**
 * Clickable without a ripple that shrinks to 0.92 while pressed, like iOS
 * `CaptureLayout.PressStyle`.
 */
internal fun Modifier.capturePress(onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) PRESSED_SCALE else 1f,
        tween(PRESS_MILLIS, easing = EaseOut),
        label = "capturePress",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
}

/** A dark round button with a white [icon]: close, help. */
@Composable
internal fun CaptureRoundButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // A 48 dp touch target around the 46 dp disc.
    Box(
        modifier = modifier
            .capturePress(onClick)
            .semantics { contentDescription = label }
            .size(RoundButtonTarget),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(RoundButtonSize)
                .background(Color.Black.copy(alpha = ROUND_BUTTON_FILL_OPACITY), CircleShape)
                .border(RoundButtonBorder, Color.White.copy(alpha = ROUND_BUTTON_BORDER_OPACITY), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                icon,
                contentDescription = null,
                modifier = Modifier.size(RoundButtonIcon),
                colorFilter = ColorFilter.tint(Color.White),
            )
        }
    }
}

/** A green disc with a tick, glowing softly: the photo was taken. */
@Composable
internal fun CaptureCheckBadge(size: Dp, modifier: Modifier = Modifier) {
    val colors = DeepIDVTheme.colors
    Box(modifier.size(size).a11yHidden(), contentAlignment = Alignment.Center) {
        Spacer(
            Modifier
                .matchParentSize()
                .dropShadow(
                    CircleShape,
                    Shadow(
                        radius = CheckGlowRadius,
                        color = colors.success.opacity(CHECK_GLOW_OPACITY),
                        offset = CheckGlowOffset,
                    ),
                )
                .background(colors.success, CircleShape),
        )
        Spacer(
            Modifier
                .size(size * CHECK_TICK_WIDTH, size * CHECK_TICK_HEIGHT)
                .drawBehind {
                    val points = tickPoints(this.size)
                    val tick = Path().apply {
                        moveTo(points[0].x, points[0].y)
                        points.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                    drawPath(
                        tick,
                        colors.onSuccess,
                        style = Stroke(
                            width = (size * CHECK_TICK_WIDTH / 6).toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                },
        )
    }
}

/**
 * Fills everything but [hole] with [color]: an even-odd fill of the whole area
 * with the hole cut out, as an oval (a face) or a rounded rectangle of
 * [cornerRadius] px (a document).
 */
internal fun DrawScope.drawCutoutScrim(
    hole: Rect,
    oval: Boolean,
    cornerRadius: Float,
    color: Color = CaptureScrimColor,
) {
    val path = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(0f, 0f, size.width, size.height))
        if (oval) {
            addOval(hole)
        } else {
            addRoundRect(RoundRect(hole, CornerRadius(cornerRadius)))
        }
    }
    drawPath(path, color)
}
