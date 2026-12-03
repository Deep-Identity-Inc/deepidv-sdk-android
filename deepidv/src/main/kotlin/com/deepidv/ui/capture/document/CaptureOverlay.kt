package com.deepidv.ui.capture.document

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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.deepidv.ui.capture.CAPTURE_SCRIM_ALPHA
import com.deepidv.ui.capture.CaptureCloseButton
import com.deepidv.ui.capture.CaptureHint
import com.deepidv.ui.capture.CaptureInstruction
import com.deepidv.ui.capture.CaptureShutterButton
import com.deepidv.ui.capture.CaptureTakeover
import com.deepidv.ui.capture.SideCapturedBadge
import com.deepidv.ui.capture.drawScrim
import com.deepidv.ui.theme.DeepIDVTheme

/**
 * The line shown for each hint. The classifier's readings borrow the nearest
 * existing line until the stage-driven overlay (Task 18) replaces this.
 */
internal fun CaptureGuidance.message(): String = when (this) {
    CaptureGuidance.Searching -> "Point the camera at your document"
    CaptureGuidance.MoveCloser -> "Move closer"
    CaptureGuidance.FitDocumentInFrame,
    CaptureGuidance.TurnToLandscape,
    CaptureGuidance.WrongWay,
    CaptureGuidance.HealthCard,
    is CaptureGuidance.OtherDocument,
    -> "Fit your document in the frame"
    CaptureGuidance.ReduceGlare -> "Reduce glare"
    CaptureGuidance.HoldSteady,
    CaptureGuidance.Identifying,
    CaptureGuidance.Connecting,
    -> "Hold steady"
}

/**
 * Everything drawn on top of the document preview.
 *
 * Takes no camera and no model — just the values to render — so it can be
 * previewed in any state, including the ones that are awkward to reach on a real
 * device, like a permanently refused permission.
 */
@Composable
internal fun CaptureOverlay(
    instruction: String,
    guidance: CaptureGuidance?,
    manualShutterVisible: Boolean,
    isProcessing: Boolean,
    permissionDenied: Boolean,
    sideLabel: String?,
    sideCaptured: Boolean,
    holdProgress: Float,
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
    val ringColor = DeepIDVTheme.colors.success

    Box(modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                // The cut-out is drawn by clearing, which needs a layer of its own
                // to clear out of rather than the window behind the preview.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            val guide = documentGuideRect(size.width, size.height, inset.toPx())
            val rect = Rect(
                left = guide.left * size.width,
                top = guide.top * size.height,
                right = guide.right * size.width,
                bottom = guide.bottom * size.height,
            )
            val corner = CornerRadius(16.dp.toPx())

            drawScrim(scrimColor) {
                drawRoundRect(
                    color = Color.Black,
                    topLeft = rect.topLeft,
                    size = rect.size,
                    cornerRadius = corner,
                    blendMode = BlendMode.Clear,
                )
            }
            drawRoundRect(
                color = Color.White.copy(alpha = 0.9f),
                topLeft = rect.topLeft,
                size = rect.size,
                cornerRadius = corner,
                style = Stroke(width = 2.dp.toPx()),
            )

            if (holdProgress > 0f) {
                // Trimmed from a measured path rather than drawn as an arc: the
                // guide is a rounded rectangle, and the ring has to trace it
                // exactly or it reads as a second, misaligned frame.
                val outline = Path().apply {
                    addRoundRect(RoundRect(rect, corner))
                }
                val measure = PathMeasure().apply { setPath(outline, false) }
                val progressPath = Path()
                measure.getSegment(0f, measure.length * holdProgress, progressPath, true)
                drawPath(
                    path = progressPath,
                    color = ringColor,
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                )
            }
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
                CaptureInstruction(instruction = instruction, sideLabel = sideLabel)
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

        if (sideCaptured) {
            SideCapturedBadge(
                label = sideLabel,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        if (isProcessing) {
            CaptureTakeover(
                title = "Almost there",
                message = "Please wait while we process your document…",
            )
        }

        if (permissionDenied) {
            CaptureTakeover(
                title = "Camera access is off",
                message = "Enable camera access in Settings to scan your document.",
                actionLabel = "Open Settings",
                onAction = onOpenSettings,
            )
        }
    }
}
