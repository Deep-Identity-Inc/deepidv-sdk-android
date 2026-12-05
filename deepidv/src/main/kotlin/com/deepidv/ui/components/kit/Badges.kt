package com.deepidv.ui.components.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.rememberReduceMotion
import com.deepidv.ui.theme.DeepIDVColors
import com.deepidv.ui.theme.DeepIDVTheme

// Working badge (iOS Kit.WorkingBadge).
private val WorkingSize = 96.dp
private val WorkingStroke = 5.dp
private val WorkingInset = 5.dp
private const val WORKING_DISC_OPACITY = 0.10f
private const val WORKING_RING_OPACITY = 0.15f
private const val WORKING_ARC_DEGREES = 0.28f * 360f
private const val WORKING_TURN_MILLIS = 1100
private const val WORKING_ICON_FRACTION = 0.34f

// Success badge (iOS Kit.SuccessBadge).
private val SuccessSize = 84.dp
private val SuccessRingStroke = 2.dp
private val SuccessShadowRadius = 16.dp
private val SuccessShadowOffset = DpOffset(0.dp, 6.dp)
private const val SUCCESS_RING_OPACITY = 0.35f
private const val SUCCESS_RING_END_SCALE = 1.45f
private const val SUCCESS_SHADOW_OPACITY = 0.4f
private const val SUCCESS_DISC_START_SCALE = 0.4f
private const val TICK_STROKE_FRACTION = 0.075f
private const val TICK_WIDTH_FRACTION = 0.42f
private const val TICK_HEIGHT_FRACTION = 0.32f
private const val SUCCESS_DAMPING = 0.62f
private const val SUCCESS_RESPONSE = 0.5

// Symbol badge (iOS Kit.SymbolBadge).
private val SymbolSize = 84.dp
private const val SYMBOL_HALO_OPACITY = 0.14f
private const val SYMBOL_INSET_FRACTION = 0.14f
private const val SYMBOL_ICON_FRACTION = 0.32f
private const val SYMBOL_START_SCALE = 0.6f
private const val SYMBOL_DAMPING = 0.65f
private const val SYMBOL_RESPONSE = 0.45

/** What a status screen's badge shows. */
internal sealed interface StatusBadge {
    /** Working: a ring turning round [icon]. */
    data class Working(val icon: ImageVector) : StatusBadge

    /** Done. */
    data object Success : StatusBadge

    /** Something needs the user: a warning sign. */
    data object Warning : StatusBadge

    /** Try again. */
    data object Retry : StatusBadge

    /** Camera access is off. */
    data object Camera : StatusBadge
}

/** The icon and colours of a [SymbolBadge]. */
internal data class SymbolBadgeSpec(val icon: ImageVector, val color: Color, val ink: Color)

/** The symbol badge this badge draws, or `null` for the working and success badges. */
internal fun StatusBadge.symbolSpec(colors: DeepIDVColors): SymbolBadgeSpec? = when (this) {
    is StatusBadge.Working, StatusBadge.Success -> null
    StatusBadge.Warning -> SymbolBadgeSpec(DeepIDVIcons.PriorityHigh, colors.warning, colors.onWarning)
    StatusBadge.Retry -> SymbolBadgeSpec(DeepIDVIcons.Refresh, colors.primary, colors.onPrimary)
    StatusBadge.Camera -> SymbolBadgeSpec(DeepIDVIcons.PhotoCamera, colors.primary, colors.onPrimary)
}

/** The tick's corners in a frame of [size]: left middle, bottom, top right. */
internal fun tickPoints(size: Size): List<Offset> = listOf(
    Offset(0f, size.height / 2 + size.height * 0.05f),
    Offset(size.width * 0.36f, size.height),
    Offset(size.width, 0f),
)

/** The badge at the top of a status screen. */
@Composable
internal fun BadgeView(badge: StatusBadge) {
    when (badge) {
        is StatusBadge.Working -> WorkingBadge(badge.icon)
        StatusBadge.Success -> SuccessBadge()
        else -> {
            val spec = checkNotNull(badge.symbolSpec(DeepIDVTheme.colors))
            SymbolBadge(spec.icon, spec.color, spec.ink)
        }
    }
}

/** A ring turning round [icon], on a soft disc. Still under reduce motion. */
@Composable
internal fun WorkingBadge(icon: ImageVector, size: Dp = WorkingSize) {
    val primary = DeepIDVTheme.colors.primary
    val rotation = if (rememberReduceMotion()) {
        null
    } else {
        rememberInfiniteTransition(label = "workingBadge").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(WORKING_TURN_MILLIS, easing = LinearEasing)),
            label = "workingArc",
        )
    }
    Box(Modifier.size(size).a11yHidden(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val stroke = WorkingStroke.toPx()
            val inset = WorkingInset.toPx()
            drawCircle(primary.opacity(WORKING_DISC_OPACITY))
            drawCircle(
                primary.opacity(WORKING_RING_OPACITY),
                radius = this.size.minDimension / 2 - inset,
                style = Stroke(stroke),
            )
            rotate(rotation?.value ?: 0f) {
                drawArc(
                    primary,
                    startAngle = 0f,
                    sweepAngle = WORKING_ARC_DEGREES,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = Size(this.size.width - 2 * inset, this.size.height - 2 * inset),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        Image(
            icon,
            contentDescription = null,
            modifier = Modifier.size(size * WORKING_ICON_FRACTION),
            colorFilter = ColorFilter.tint(primary),
        )
    }
}

/**
 * A green disc whose tick draws in, with a ring that pulses out once. One
 * spring drives all three; under reduce motion it shows the final state at once.
 */
@Composable
internal fun SuccessBadge(size: Dp = SuccessSize) {
    val colors = DeepIDVTheme.colors
    val reduceMotion = rememberReduceMotion()
    val shown = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduceMotion) {
            shown.animateTo(1f, spring(SUCCESS_DAMPING, springStiffness(SUCCESS_RESPONSE)))
        }
    }
    Box(Modifier.size(size).a11yHidden(), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    val p = shown.value
                    val scale = lerp(1f, SUCCESS_RING_END_SCALE, p)
                    scaleX = scale
                    scaleY = scale
                    alpha = (1f - p).coerceIn(0f, 1f)
                },
        ) {
            val stroke = SuccessRingStroke.toPx()
            drawCircle(
                colors.success.opacity(SUCCESS_RING_OPACITY),
                radius = this.size.minDimension / 2,
                style = Stroke(stroke),
            )
        }
        Spacer(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    val scale = lerp(SUCCESS_DISC_START_SCALE, 1f, shown.value)
                    scaleX = scale
                    scaleY = scale
                }
                .dropShadow(
                    CircleShape,
                    Shadow(
                        radius = SuccessShadowRadius,
                        color = colors.success.opacity(SUCCESS_SHADOW_OPACITY),
                        offset = SuccessShadowOffset,
                    ),
                )
                .background(colors.success, CircleShape),
        )
        Spacer(
            Modifier
                .size(size * TICK_WIDTH_FRACTION, size * TICK_HEIGHT_FRACTION)
                .drawWithCache {
                    val points = tickPoints(this.size)
                    val tick = Path().apply {
                        moveTo(points[0].x, points[0].y)
                        points.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                    val measure = PathMeasure().apply { setPath(tick, forceClosed = false) }
                    val drawn = Path()
                    val stroke = Stroke(
                        width = (size * TICK_STROKE_FRACTION).toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                    onDrawBehind {
                        val p = shown.value.coerceIn(0f, 1f)
                        if (p > 0f) {
                            drawn.reset()
                            measure.getSegment(0f, measure.length * p, drawn, startWithMoveTo = true)
                            drawPath(drawn, colors.onSuccess, style = stroke)
                        }
                    }
                },
        )
    }
}

/** [icon] in a tinted disc that pops in. */
@Composable
internal fun SymbolBadge(icon: ImageVector, color: Color, ink: Color = Color.White, size: Dp = SymbolSize) {
    val reduceMotion = rememberReduceMotion()
    val shown = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduceMotion) {
            shown.animateTo(1f, spring(SYMBOL_DAMPING, springStiffness(SYMBOL_RESPONSE)))
        }
    }
    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                val p = shown.value
                val scale = lerp(SYMBOL_START_SCALE, 1f, p)
                scaleX = scale
                scaleY = scale
                alpha = p.coerceIn(0f, 1f)
            }
            .a11yHidden(),
        contentAlignment = Alignment.Center,
    ) {
        Spacer(Modifier.matchParentSize().background(color.opacity(SYMBOL_HALO_OPACITY), CircleShape))
        Spacer(
            Modifier
                .matchParentSize()
                .padding(size * SYMBOL_INSET_FRACTION)
                .background(color, CircleShape),
        )
        Image(
            icon,
            contentDescription = null,
            modifier = Modifier.size(size * SYMBOL_ICON_FRACTION),
            colorFilter = ColorFilter.tint(ink),
        )
    }
}
