package com.deepidv.ui.components.kit

import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.rememberReduceMotion
import com.deepidv.ui.theme.DeepIDVColors
import com.deepidv.ui.theme.DeepIDVTheme
import kotlin.math.roundToInt

private val BarHeight = 5.dp
private val MinFill = 6.dp
private const val FILL_MILLIS = 120
private const val SWEEP_MILLIS = 900
private const val SWEEP_WIDTH = 0.4f
private const val SWEEP_TRAVEL = 0.6f
private const val TRACK_OPACITY = 0.22f

/** A capture stage's colour, by what the stage means. */
internal enum class ProgressTone {
    /** Waiting for a document. */
    IDLE,

    /** A document is in view and being worked on. */
    ACTIVE,
    WARNING,
    ERROR,

    /** Ready, or captured. */
    SUCCESS;

    fun color(colors: DeepIDVColors): Color = when (this) {
        IDLE -> colors.grey.s50
        ACTIVE -> colors.primary
        WARNING -> colors.warning
        ERROR -> colors.error
        SUCCESS -> colors.success
    }
}

/**
 * The filled width of a determinate bar: [progress] of [total], at least 6 dp
 * so an empty bar still shows a nub, but never over [total] (a bar narrower
 * than 6 dp is simply full).
 */
internal fun determinateWidth(total: Dp, progress: Float): Dp {
    val fraction = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
    return min(total, max(MinFill, total * fraction))
}

/**
 * A thin capsule bar: filling to [progress] (0–1), or, when it is `null`, a
 * 40 % bar sweeping back and forth (still under reduce motion).
 */
@Composable
internal fun DeepIDVProgressBar(
    progress: Float?,
    tone: ProgressTone,
    modifier: Modifier = Modifier,
    track: Color = Color.White.copy(alpha = TRACK_OPACITY),
) {
    val fill = tone.color(DeepIDVTheme.colors)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(BarHeight)
            .background(track, CircleShape)
            .a11yHidden(),
    ) {
        val total = maxWidth
        if (progress != null) {
            val width by animateDpAsState(
                determinateWidth(total, progress),
                tween(FILL_MILLIS, easing = LinearEasing),
                label = "progressFill",
            )
            Box(Modifier.width(width).fillMaxHeight().background(fill, CircleShape))
        } else {
            val reduceMotion = rememberReduceMotion()
            val sweep = if (reduceMotion) {
                null
            } else {
                rememberInfiniteTransition(label = "progressSweep").animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(SWEEP_MILLIS, easing = EaseInOut), RepeatMode.Reverse),
                    label = "progressSweepOffset",
                )
            }
            val travelPx = constraints.maxWidth * SWEEP_TRAVEL
            Box(
                Modifier
                    .offset { IntOffset((travelPx * (sweep?.value ?: 0f)).roundToInt(), 0) }
                    .width(total * SWEEP_WIDTH)
                    .fillMaxHeight()
                    .background(fill, CircleShape),
            )
        }
    }
}
