package com.deepidv.ui.capture

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.R
import com.deepidv.ui.theme.DeepIDVTheme

/**
 * The pieces both capture overlays are built from.
 *
 * Shared rather than written twice, so the document and selfie screens cannot
 * drift into looking like they came from different products — and so the
 * permission dead-end, which is the one path a person is most likely to get
 * stuck on, behaves identically on both.
 */

/** How dark the area outside the guide is drawn. */
internal const val CAPTURE_SCRIM_ALPHA = 0.6f

/** Draws a close affordance in the corner. */
@Composable
internal fun CaptureCloseButton(onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val closeDescription = stringResource(R.string.deepidv_cancel)
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(DeepIDVTheme.colors.grey.s900.copy(alpha = 0.4f))
            .clickable(onClick = onCancel)
            .semantics { contentDescription = closeDescription },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(Color.White, Offset(0f, 0f), Offset(size.width, size.height), stroke.width, stroke.cap)
            drawLine(Color.White, Offset(size.width, 0f), Offset(0f, size.height), stroke.width, stroke.cap)
        }
    }
}

/** The manual shutter, offered once auto-capture has had its chance. */
@Composable
internal fun CaptureShutterButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shutterDescription = stringResource(R.string.deepidv_take_photo)
    Box(
        modifier = modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.2f))
            .border(3.dp, Color.White, CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = shutterDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** The instruction block above the guide: which side, then what to do. */
@Composable
internal fun CaptureInstruction(
    instruction: String,
    sideLabel: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.xs),
    ) {
        if (sideLabel != null) {
            BasicText(
                text = sideLabel,
                style = DeepIDVTheme.typography.button(12.sp).copy(
                    color = DeepIDVTheme.colors.grey.s400,
                    textAlign = TextAlign.Center,
                ),
            )
        }
        BasicText(
            text = instruction,
            style = DeepIDVTheme.typography.heading(20.sp).copy(
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

/** A single line of live guidance, below the guide. */
@Composable
internal fun CaptureHint(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(DeepIDVTheme.colors.grey.s900.copy(alpha = 0.7f))
            .padding(
                horizontal = DeepIDVTheme.spacing.md,
                vertical = DeepIDVTheme.spacing.sm,
            ),
    ) {
        BasicText(
            text = text,
            style = DeepIDVTheme.typography.body(14.sp).copy(
                color = Color.White,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

/**
 * A full-surface message that replaces the camera.
 *
 * Used for the two states where the live view is no longer worth looking at:
 * the images are away and being processed, or access was refused and there is
 * nothing to look at in the first place.
 */
@Composable
internal fun CaptureTakeover(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DeepIDVTheme.colors.grey.s900.copy(alpha = 0.92f))
            .padding(DeepIDVTheme.spacing.lg),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.sm),
        ) {
            BasicText(
                text = title,
                style = DeepIDVTheme.typography.heading().copy(
                    color = Color.White,
                    textAlign = TextAlign.Center,
                ),
            )
            BasicText(
                text = message,
                style = DeepIDVTheme.typography.body().copy(
                    color = DeepIDVTheme.colors.grey.s400,
                    textAlign = TextAlign.Center,
                ),
            )
            if (actionLabel != null && onAction != null) {
                Box(
                    modifier = Modifier
                        .padding(top = DeepIDVTheme.spacing.sm)
                        .clip(RoundedCornerShape(8.dp))
                        .background(DeepIDVTheme.colors.primary)
                        .clickable(onClick = onAction)
                        .padding(
                            horizontal = DeepIDVTheme.spacing.lg,
                            vertical = DeepIDVTheme.spacing.sm,
                        ),
                ) {
                    BasicText(
                        text = actionLabel,
                        style = DeepIDVTheme.typography.button(16.sp).copy(
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
            }
        }
    }
}

/** The beat of confirmation shown after a side is taken. */
@Composable
internal fun SideCapturedBadge(label: String?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.sm),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(DeepIDVTheme.colors.success),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(28.dp)) {
                val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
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
            }
        }
        if (label != null) {
            BasicText(
                text = "$label captured",
                style = DeepIDVTheme.typography.body(14.sp).copy(color = Color.White),
            )
        }
    }
}

/**
 * Darkens everything except [cutout], which is cleared straight back out again.
 *
 * The clear needs somewhere to clear from, so the caller must composite this
 * offscreen — otherwise the blend punches through to whatever is behind the
 * whole window rather than to the preview underneath.
 */
internal fun DrawScope.drawScrim(
    color: Color,
    cutout: DrawScope.() -> Unit,
) {
    drawRect(color = color, topLeft = Offset.Zero, size = Size(size.width, size.height))
    cutout()
}
