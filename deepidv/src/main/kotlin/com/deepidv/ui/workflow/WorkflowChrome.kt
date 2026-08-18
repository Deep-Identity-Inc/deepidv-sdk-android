package com.deepidv.ui.workflow

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.ui.flow.FlowProgress
import com.deepidv.ui.theme.DeepIDVTheme

/**
 * Everything the workflow runner draws that is not a capture surface.
 *
 * The steps bring their own screens — the camera, the picker, the detector — so
 * what is left is the space between them: the wait while the server is asked
 * where the run is, and the two places a person is offered a decision.
 */

/** The wait while a session is opened, re-read, or confirmed. */
@Composable
internal fun WorkflowLoading(message: String, modifier: Modifier = Modifier) {
    FlowProgress(message = message, modifier = modifier)
}

/**
 * A run that never got going.
 *
 * [onRetry] is absent when going again could not possibly help — a session that
 * has already been started cannot be started twice, and offering to try talks
 * past what the server actually said. Dismissing always works, and it is what
 * hands the failure back to the host.
 */
@Composable
internal fun WorkflowEntryFailure(
    message: String,
    onRetry: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    WorkflowSurface(
        title = "We couldn't start your verification",
        message = message,
        modifier = modifier,
    ) {
        if (onRetry != null) {
            WorkflowButton(label = "Try again", onClick = onRetry, primary = true)
        }
        WorkflowButton(label = "Dismiss", onClick = onDismiss, primary = onRetry == null)
    }
}

/**
 * An attempt that did not land, on a step that has budget for another.
 *
 * [attemptsRemaining] is the server's count and is shown as given, never
 * computed: the run's budget is not the device's to reason about, and a number
 * derived here could disagree with the one the next submission is judged against.
 */
@Composable
internal fun WorkflowStepRetry(
    title: String,
    message: String,
    attemptsRemaining: Int?,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    WorkflowSurface(
        title = title,
        message = message,
        footnote = attemptsRemaining?.let { remaining ->
            if (remaining == 1) "1 attempt remaining" else "$remaining attempts remaining"
        },
        modifier = modifier,
    ) {
        WorkflowButton(label = "Try again", onClick = onRetry, primary = true)
        WorkflowButton(label = "Cancel", onClick = onCancel, primary = false)
    }
}

/** The dead end when camera access has been refused for good. */
@Composable
internal fun WorkflowPermissionDenied(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    WorkflowSurface(
        title = "Camera access needed",
        message = "Enable camera access in Settings to finish your verification.",
        modifier = modifier,
    ) {
        WorkflowButton(label = "Open Settings", onClick = onOpenSettings, primary = true)
    }
}

/** Heading, explanation, an optional note, then whatever the caller offers to do next. */
@Composable
private fun WorkflowSurface(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    footnote: String? = null,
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
            if (footnote != null) {
                BasicText(
                    text = footnote,
                    style = DeepIDVTheme.typography.body(14.sp).copy(
                        color = DeepIDVTheme.colors.grey.s500,
                        textAlign = TextAlign.Center,
                    ),
                )
            }
            actions()
        }
    }
}

/** The one button shape these surfaces use, filled or outlined. */
@Composable
private fun WorkflowButton(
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
