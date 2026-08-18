package com.deepidv.ui.capture.selfie

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.deepidv.ui.capture.CAPTURE_SCRIM_ALPHA
import com.deepidv.ui.capture.CaptureCloseButton
import com.deepidv.ui.capture.CaptureHint
import com.deepidv.ui.capture.CaptureInstruction
import com.deepidv.ui.capture.CaptureShutterButton
import com.deepidv.ui.capture.CaptureTakeover
import com.deepidv.ui.capture.drawScrim
import com.deepidv.ui.theme.DeepIDVTheme
import kotlin.math.min

/** Width over height of the selfie guide — a head is taller than it is wide. */
internal const val SELFIE_GUIDE_ASPECT = 0.78f

/** The line shown for each hint. */
internal fun SelfieGuidance.message(): String = when (this) {
    SelfieGuidance.NO_FACE -> "Look at the camera"
    SelfieGuidance.MULTIPLE_FACES -> "Only your face should be visible"
    SelfieGuidance.MOVE_CLOSER -> "Move closer"
    SelfieGuidance.CENTER_FACE -> "Center your face in the circle"
    SelfieGuidance.HOLD_STEADY -> "Hold steady"
}

/**
 * Everything drawn on top of the selfie preview.
 *
 * The document overlay's counterpart, minus the parts a single-shot capture has
 * no use for: no side label, no captured-side beat, and no progress ring, since
 * selfie stability is counted in frames rather than held on a clock.
 */
@Composable
internal fun SelfieOverlay(
    instruction: String,
    guidance: SelfieGuidance?,
    manualShutterVisible: Boolean,
    permissionDenied: Boolean,
    onManualCapture: () -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Whether the result has already been reported. The close affordance is
     * withdrawn then: cancelling is no longer possible, and a button that does
     * nothing is worse than none — the host owns what happens next.
     */
    finished: Boolean = false,
) {
    val inset = DeepIDVTheme.spacing.lg
    val scrimColor = DeepIDVTheme.colors.grey.s900.copy(alpha = CAPTURE_SCRIM_ALPHA)

    Box(modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            val insetPx = inset.toPx()
            val availableWidth = (size.width - insetPx * 2f).coerceAtLeast(1f)
            val availableHeight = (size.height - insetPx * 2f).coerceAtLeast(1f)
            val ovalWidth = min(availableWidth, availableHeight * SELFIE_GUIDE_ASPECT)
            val ovalHeight = ovalWidth / SELFIE_GUIDE_ASPECT
            val topLeft = Offset(
                x = (size.width - ovalWidth) / 2f,
                y = (size.height - ovalHeight) / 2f,
            )
            val ovalSize = Size(ovalWidth, ovalHeight)

            drawScrim(scrimColor) {
                drawOval(
                    color = Color.Black,
                    topLeft = topLeft,
                    size = ovalSize,
                    blendMode = BlendMode.Clear,
                )
            }
            drawOval(
                color = Color.White.copy(alpha = 0.9f),
                topLeft = topLeft,
                size = ovalSize,
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inset),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.lg),
            ) {
                if (!finished) {
                    CaptureCloseButton(onCancel = onCancel, modifier = Modifier.align(Alignment.Start))
                }
                CaptureInstruction(instruction = instruction, sideLabel = null)
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.md),
            ) {
                if (guidance != null) CaptureHint(text = guidance.message())
                if (manualShutterVisible) CaptureShutterButton(onClick = onManualCapture)
            }
        }

        if (permissionDenied) {
            CaptureTakeover(
                title = "Camera access is off",
                message = "Enable camera access in Settings to take a selfie.",
                actionLabel = "Open Settings",
                onAction = onOpenSettings,
            )
        }
    }
}
