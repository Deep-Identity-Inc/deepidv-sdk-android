package com.deepidv.ui.flow

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.deepidv.ui.theme.DeepIDVTheme

/**
 * The waiting screen between the last capture and the verdict.
 *
 * Hand-drawn rather than borrowed from Material: the SDK ships no Material
 * dependency, so an indeterminate spinner is an arc and a rotation.
 */
@Composable
internal fun FlowProgress(message: String, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "flowProgress")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "flowProgressAngle",
    )
    val trackColor = DeepIDVTheme.colors.grey.s300
    val indicatorColor = DeepIDVTheme.colors.primary

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DeepIDVTheme.colors.grey.s100)
            .padding(DeepIDVTheme.spacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.lg),
        ) {
            Canvas(Modifier.size(48.dp)) {
                val stroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = stroke,
                )
                drawArc(
                    color = indicatorColor,
                    startAngle = angle,
                    sweepAngle = 90f,
                    useCenter = false,
                    style = stroke,
                )
            }
            BasicText(
                text = message,
                style = DeepIDVTheme.typography.body().copy(
                    color = DeepIDVTheme.colors.grey.s700,
                    textAlign = TextAlign.Center,
                ),
            )
        }
    }
}
