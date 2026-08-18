package com.deepidv.ui.liveness

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.FaceLivenessResult
import com.deepidv.ui.flow.FlowProgress
import com.deepidv.ui.theme.DeepIDVTheme

/**
 * Everything the liveness screen draws that is not the detector.
 *
 * The challenge itself is AWS's own UI and is not ours to restyle, so these are
 * the only surfaces where the SDK's own look applies: what comes before it, and
 * what comes after. They are built from theme tokens and foundation primitives
 * like the rest of the SDK's chrome, even though the detector drags Material in
 * behind them.
 */

/** The wait while a session is minted, or a verdict is read back. */
@Composable
internal fun LivenessLoading(message: String, modifier: Modifier = Modifier) {
    FlowProgress(message = message, modifier = modifier)
}

/**
 * The verdict.
 *
 * A check that ran and decided against the person is shown here rather than as
 * an error, because that is what it is. [onProceed] is offered only when there
 * is somewhere to proceed to — on the standalone screen there is not, and the
 * result has already gone back to the host.
 */
@Composable
internal fun LivenessOutcome(
    result: FaceLivenessResult,
    onRetry: () -> Unit,
    onProceed: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val passed = result.passed
    LivenessSurface(
        badgeColor = if (passed) DeepIDVTheme.colors.success else DeepIDVTheme.colors.error,
        badgePassed = passed,
        title = if (passed) "Liveness confirmed" else "We couldn't verify you",
        message = if (passed) {
            "Thanks — that's everything we needed."
        } else {
            "The check didn't confirm a live face. You can try again."
        },
        modifier = modifier,
    ) {
        if (!passed) {
            LivenessButton(label = "Try again", onClick = onRetry, primary = true)
            if (onProceed != null) {
                LivenessButton(label = "Continue anyway", onClick = onProceed, primary = false)
            }
        }
    }
}

/**
 * A check that produced no verdict at all.
 *
 * [onRetry] is absent when starting over would make no sense — a cancellation is
 * the person saying they are done, and offering to go again talks past them.
 */
@Composable
internal fun LivenessFailure(
    message: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    LivenessSurface(
        badgeColor = DeepIDVTheme.colors.error,
        badgePassed = false,
        title = "Liveness check failed",
        message = message,
        modifier = modifier,
    ) {
        if (onRetry != null) {
            LivenessButton(label = "Try again", onClick = onRetry, primary = true)
        }
    }
}

/** The dead end when camera access has been refused for good. */
@Composable
internal fun LivenessPermissionDenied(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LivenessSurface(
        badgeColor = DeepIDVTheme.colors.warning,
        badgePassed = false,
        title = "Camera access needed",
        message = "Enable camera access in Settings to run the liveness check.",
        modifier = modifier,
    ) {
        LivenessButton(label = "Open Settings", onClick = onOpenSettings, primary = true)
    }
}

/** Badge, heading, explanation, then whatever the caller offers to do next. */
@Composable
private fun LivenessSurface(
    badgeColor: Color,
    badgePassed: Boolean,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DeepIDVTheme.colors.grey.s100)
            .padding(DeepIDVTheme.spacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.md),
        ) {
            LivenessBadge(color = badgeColor, passed = badgePassed)
            BasicText(
                text = title,
                style = DeepIDVTheme.typography.heading().copy(
                    color = DeepIDVTheme.colors.grey.s800,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                ),
            )
            BasicText(
                text = message,
                style = DeepIDVTheme.typography.body().copy(
                    color = DeepIDVTheme.colors.grey.s600,
                    textAlign = TextAlign.Center,
                ),
            )
            actions()
        }
    }
}

/** A filled circle carrying either a tick or a cross. */
@Composable
private fun LivenessBadge(color: Color, passed: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(28.dp)) {
            val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            if (passed) {
                drawLine(
                    Color.White,
                    Offset(size.width * 0.1f, size.height * 0.55f),
                    Offset(size.width * 0.4f, size.height * 0.85f),
                    stroke.width,
                    stroke.cap,
                )
                drawLine(
                    Color.White,
                    Offset(size.width * 0.4f, size.height * 0.85f),
                    Offset(size.width * 0.9f, size.height * 0.2f),
                    stroke.width,
                    stroke.cap,
                )
            } else {
                drawLine(
                    Color.White,
                    Offset(size.width * 0.15f, size.height * 0.15f),
                    Offset(size.width * 0.85f, size.height * 0.85f),
                    stroke.width,
                    stroke.cap,
                )
                drawLine(
                    Color.White,
                    Offset(size.width * 0.85f, size.height * 0.15f),
                    Offset(size.width * 0.15f, size.height * 0.85f),
                    stroke.width,
                    stroke.cap,
                )
            }
        }
    }
}

/** The one button shape these surfaces use, filled or outlined. */
@Composable
private fun LivenessButton(
    label: String,
    onClick: () -> Unit,
    primary: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .then(
                if (primary) {
                    Modifier.background(DeepIDVTheme.colors.primary)
                } else {
                    Modifier.border(1.dp, DeepIDVTheme.colors.grey.s400, shape)
                },
            )
            .clickable(onClick = onClick)
            .padding(
                horizontal = DeepIDVTheme.spacing.lg,
                vertical = DeepIDVTheme.spacing.sm,
            ),
    ) {
        BasicText(
            text = label,
            style = DeepIDVTheme.typography.button(16.sp).copy(
                color = if (primary) Color.White else DeepIDVTheme.colors.grey.s700,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}
