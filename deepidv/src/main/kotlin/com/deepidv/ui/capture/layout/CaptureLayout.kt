package com.deepidv.ui.capture.layout

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.deepidv.R
import com.deepidv.ui.localization.resolve
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Shadow as TextShadow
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

/** What a screen reader says for the instruction: the title, then the subtitle. */
internal fun instructionDescription(title: String, subtitle: String?): String =
    if (subtitle == null) title else "$title. $subtitle"

private const val INSTRUCTION_MILLIS = 250
private val InstructionTitleSize = 26.sp
private val InstructionSubtitleSize = 16.sp
private const val MIN_TEXT_SCALE = 0.8f
private const val TEXT_SHADOW_OPACITY = 0.35f
private val TextShadowRadius = 8.dp
private val TextShadowY = 1.dp

/**
 * The title and subtitle over a capture window, crossfading when they change
 * and read out politely: one live region, exposing only the target words so a
 * crossfade never reads old and new together. Each line shrinks to 80% to fit
 * two lines rather than truncate. iOS `minimumScaleFactor(0.8)`, `.combine`.
 *
 * With [liveRegion] `false` the words are still one focusable element, but a
 * live region elsewhere speaks their changes (the document flow's, which
 * outlives its screen switches).
 */
@Composable
internal fun CaptureInstruction(
    title: UiText,
    subtitle: UiText?,
    reduceMotion: Boolean,
    subtitleOpacity: Float,
    modifier: Modifier = Modifier,
    liveRegion: Boolean = true,
) {
    val colors = DeepIDVTheme.colors
    val typography = DeepIDVTheme.typography
    val density = LocalDensity.current
    val shadow = with(density) {
        TextShadow(
            color = Color.Black.copy(alpha = TEXT_SHADOW_OPACITY),
            offset = Offset(0f, TextShadowY.toPx()),
            blurRadius = TextShadowRadius.toPx(),
        )
    }
    val words = title.resolve() to subtitle?.resolve()
    Crossfade(
        targetState = words,
        animationSpec = if (reduceMotion) snap() else tween(INSTRUCTION_MILLIS),
        label = "instruction",
        modifier = modifier.clearAndSetSemantics {
            contentDescription = instructionDescription(words.first, words.second)
            if (liveRegion) this.liveRegion = LiveRegionMode.Polite
        },
    ) { (titleText, subtitleText) ->
        // Full width, so the lines centre on the words' column rather than
        // sitting at its start (the cross-fade's box aligns its content there).
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.sm),
        ) {
            BasicText(
                titleText,
                style = typography.heading(InstructionTitleSize).copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.grey.s50,
                    textAlign = TextAlign.Center,
                    shadow = shadow,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                autoSize = shrinkToFit(InstructionTitleSize),
            )
            if (subtitleText != null) {
                BasicText(
                    subtitleText,
                    style = typography.body(InstructionSubtitleSize).copy(
                        color = colors.grey.s50.opacity(subtitleOpacity),
                        textAlign = TextAlign.Center,
                        shadow = shadow,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = shrinkToFit(InstructionSubtitleSize),
                )
            }
        }
    }
}

/** Shrinks to at most 80% of [size] to fit, as iOS `minimumScaleFactor(0.8)`. */
private fun shrinkToFit(size: TextUnit): TextAutoSize =
    TextAutoSize.StepBased(minFontSize = size * MIN_TEXT_SCALE, maxFontSize = size)

private val ShutterSpacing = 10.dp
private val ShutterDisc = 62.dp
private val ShutterRing = 78.dp
private val ShutterRingStroke = 4.dp
private const val SHUTTER_MILLIS = 300
private const val SHUTTER_HINT_FILL_OPACITY = 0.45f

/**
 * The manual shutter: a "Having trouble? Take the photo yourself" capsule over
 * a 62 dp disc in a 78 dp ring, sliding up from the bottom when [visible]
 * (no motion under reduce motion).
 */
@Composable
internal fun CaptureManualShutter(
    visible: Boolean,
    onClick: () -> Unit,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = DeepIDVTheme.colors
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reduceMotion) {
            EnterTransition.None
        } else {
            slideInVertically(tween(SHUTTER_MILLIS, easing = EaseOut)) { it } +
                fadeIn(tween(SHUTTER_MILLIS, easing = EaseOut))
        },
        exit = if (reduceMotion) {
            ExitTransition.None
        } else {
            slideOutVertically(tween(SHUTTER_MILLIS, easing = EaseOut)) { it } +
                fadeOut(tween(SHUTTER_MILLIS, easing = EaseOut))
        },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ShutterSpacing),
        ) {
            BasicText(
                stringResource(R.string.deepidv_having_trouble_take_the_photo_yourself),
                modifier = Modifier
                    .background(Color.Black.copy(alpha = SHUTTER_HINT_FILL_OPACITY), RoundedCornerShape(percent = 50))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                style = DeepIDVTheme.typography.body(14.sp).copy(
                    fontWeight = FontWeight.Medium,
                    color = colors.grey.s50,
                    textAlign = TextAlign.Center,
                ),
            )
            val shutterLabel = stringResource(R.string.deepidv_take_photo)
            Box(
                Modifier
                    .capturePress(onClick)
                    .semantics { contentDescription = shutterLabel }
                    .size(ShutterRing)
                    .border(ShutterRingStroke, colors.grey.s50, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(ShutterDisc).background(colors.grey.s50, CircleShape))
            }
        }
    }
}

/**
 * Places the content (at its own size) so its centre sits at [center], in the
 * parent's px coordinates. The point is read at placement time, so an animated
 * shape moves the content without recomposing it.
 */
internal fun Modifier.centredAt(center: Density.(parent: Size) -> Offset): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val parent = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val density: Density = this
        layout(constraints.maxWidth, constraints.maxHeight) {
            val c = density.center(parent)
            placeable.place((c.x - placeable.width / 2f).roundToInt(), (c.y - placeable.height / 2f).roundToInt())
        }
    }

/** Sizes and places the content to exactly [rect], in the parent's px coordinates. */
internal fun Modifier.placedIn(rect: () -> Rect): Modifier =
    layout { measurable, constraints ->
        val r = rect()
        val placeable = measurable.measure(
            Constraints.fixed(r.width.roundToInt().coerceAtLeast(0), r.height.roundToInt().coerceAtLeast(0)),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(r.left.roundToInt(), r.top.roundToInt())
        }
    }
