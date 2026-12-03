package com.deepidv.ui.capture.document

import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.deepidv.FileInput
import com.deepidv.R
import com.deepidv.ui.capture.document.classifier.ShownDocument
import com.deepidv.ui.capture.layout.CaptureCheckBadge
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.capture.layout.CaptureInstruction
import com.deepidv.ui.capture.layout.CaptureManualShutter
import com.deepidv.ui.capture.layout.CaptureRoundButton
import com.deepidv.ui.capture.layout.centredAt
import com.deepidv.ui.capture.layout.drawCutoutScrim
import com.deepidv.ui.capture.layout.placedIn
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.DeepIDVProgressBar
import com.deepidv.ui.components.kit.ProgressTone
import com.deepidv.ui.components.kit.SecureNote
import com.deepidv.ui.components.kit.opacity
import com.deepidv.ui.components.kit.springStiffness
import com.deepidv.ui.components.rememberHaptics
import com.deepidv.ui.components.rememberReduceMotion
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVTheme
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Window (iOS CaptureLayout.Window).
private val WindowRadius = DocumentWindowLayout.RADIUS_DP.dp
private val WindowStroke = 3.dp
private val WindowGlow = 14.dp
private const val GLOW_IDLE_OPACITY = 0.25f
private const val GLOW_OPACITY = 0.6f
private const val PULSE_MIN = 0.55f
private const val PULSE_MILLIS = 1100
private const val TONE_MILLIS = 300

// The photo frozen in the window, and its badge.
private val CheckSize = 44.dp
private val CheckInset = 6.dp
private const val PHOTO_FROM_SCALE = 1.03f
private const val CHECK_FROM = 0.4f
private const val PHOTO_DAMPING = 0.7f
private const val PHOTO_RESPONSE = 0.4
/** The longest side, in px, the captured photo is decoded to for the screen. */
internal const val CAPTURED_PHOTO_MAX_SIDE = 1280

// Words and note (iOS CaptureOverlayView.cameraScreen).
private val InstructionLift = 64.dp
private val InstructionMaxWidth = 640.dp
private const val SUBTITLE_OPACITY = 0.72f
private val NoteDrop = 32.dp

// Pill (iOS CaptureLayout.Pill). The frosted capsule is the round button's dark stand-in.
private const val PILL_FILL_OPACITY = 0.45f
private const val PILL_BORDER_OPACITY = 0.7f
private val PillBorder = 1.5.dp
private val PillIcon = 16.dp
private val PillSpinner = 12.dp
private const val PILL_SHADOW_OPACITY = 0.3f
private val PillShadowRadius = 10.dp
private val PillShadowY = 4.dp
private const val PILL_FROM_SCALE = 0.9f
private const val PILL_MILLIS = 300
private const val SPINNER_MILLIS = 1000

// Chrome.
private val ProgressWidth = 140.dp
private val ChromeRow = 48.dp

private val CapsuleShape = RoundedCornerShape(percent = 50)

/**
 * The document camera screen drawn over the live preview, ported from iOS
 * `CaptureOverlayView.cameraScreen` and its chrome: the darkened surround with
 * a document-shaped [window] (px, in this overlay's coordinates), the window's
 * tone-coloured outline, the instruction above it, the recognised document on
 * its top edge, the encryption note below, a close button and progress bar at
 * the top, and help and the manual shutter at the bottom. A captured side
 * freezes in the window with a tick.
 *
 * Only the camera screen: the flip, done and camera-off screens are separate
 * (`CaptureScreens.kt`), and the stage haptics ([StageHaptics]) play above
 * them all, so the last side's success is felt as the done screen comes in.
 * [photo] is the side just taken, decoded ([rememberDecodedPhoto]).
 *
 * The instruction is one TalkBack element but not a live region: the flow's
 * single live region ([captureAnnouncement]) speaks every stage change, on
 * this screen and the ones that replace it.
 *
 * [onCancel] is `null` once the result is out (nothing is left to cancel);
 * [onHelp] `null` hides the help button.
 */
@Composable
internal fun CaptureOverlay(
    state: DocumentCaptureModel.State,
    copy: CaptureCopy,
    window: Rect,
    photo: ImageBitmap?,
    onManualCapture: () -> Unit,
    onCancel: (() -> Unit)?,
    onHelp: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReduceMotion()
    val stage = state.stage
    Box(modifier.fillMaxSize()) {
        CaptureSurface(
            stage = stage,
            copy = copy,
            window = window,
            shown = state.shownDocument,
            photo = photo,
            reduceMotion = reduceMotion,
        )
        CaptureChrome(
            progress = captureProgress(stage, state.holdProgress),
            tone = stage.tone(),
            manualShutterVisible = state.manualShutterVisible,
            onManualCapture = onManualCapture,
            onCancel = onCancel,
            onHelp = onHelp,
            reduceMotion = reduceMotion,
        )
    }
}

/**
 * Plays [stageHaptic] when the stage changes (not for the stage the screen
 * opens on, as iOS `onChange`). Composed above the screen switch, so it plays
 * whichever screen the stage brings in.
 */
@Composable
internal fun StageHaptics(stage: CaptureStage) {
    val haptics = rememberHaptics()
    val last = remember { arrayOf(stage) }
    LaunchedEffect(stage) {
        if (stage == last[0]) return@LaunchedEffect
        last[0] = stage
        stageHaptic(stage)?.let(haptics)
    }
}

/** The edge-to-edge drawing: surround, window, photo, words, pill and note. */
@Composable
private fun CaptureSurface(
    stage: CaptureStage,
    copy: CaptureCopy,
    window: Rect,
    shown: ShownDocument?,
    photo: ImageBitmap?,
    reduceMotion: Boolean,
) {
    val colors = DeepIDVTheme.colors
    val tone = stage.tone()
    val toneColor by animateColorAsState(tone.color(colors), tween(TONE_MILLIS), label = "windowTone")
    val pulse = if (windowPulses(stage, reduceMotion)) {
        rememberInfiniteTransition(label = "windowPulse").animateFloat(
            initialValue = 1f,
            targetValue = PULSE_MIN,
            animationSpec = infiniteRepeatable(tween(PULSE_MILLIS, easing = EaseInOut), RepeatMode.Reverse),
            label = "windowPulseAlpha",
        )
    } else {
        null
    }
    val frozen = photo.takeIf { stage == CaptureStage.Captured }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wordsWidth = minOf(maxWidth - DeepIDVTheme.spacing.lg * 2, InstructionMaxWidth).coerceAtLeast(0.dp)

        Canvas(Modifier.fillMaxSize().a11yHidden()) {
            drawCutoutScrim(window, oval = false, cornerRadius = WindowRadius.toPx())
        }

        if (frozen != null) FrozenPhoto(frozen, window, reduceMotion)

        Canvas(Modifier.fillMaxSize().a11yHidden()) {
            val glow = toneColor.opacity(if (tone == ProgressTone.IDLE) GLOW_IDLE_OPACITY else GLOW_OPACITY)
            drawWindowOutline(window, toneColor, glow, alpha = pulse?.value ?: 1f)
        }

        CaptureInstruction(
            title = copy.title,
            subtitle = copy.subtitle,
            reduceMotion = reduceMotion,
            subtitleOpacity = SUBTITLE_OPACITY,
            liveRegion = false,
            modifier = Modifier
                .centredAt { Offset(window.center.x, window.top - InstructionLift.toPx()) }
                .width(wordsWidth),
        )

        AnimatedContent(
            targetState = capturePill(stage, shown),
            transitionSpec = {
                if (reduceMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    (fadeIn(tween(PILL_MILLIS)) + scaleIn(tween(PILL_MILLIS), PILL_FROM_SCALE)) togetherWith
                        (fadeOut(tween(PILL_MILLIS)) + scaleOut(tween(PILL_MILLIS), PILL_FROM_SCALE))
                }
            },
            contentAlignment = Alignment.Center,
            label = "pill",
            modifier = Modifier.centredAt { Offset(window.center.x, window.top) },
        ) { pill ->
            if (pill != null) CapturePillView(pill, reduceMotion)
        }

        SecureNote(
            onCamera = true,
            modifier = Modifier
                .centredAt { Offset(window.center.x, window.bottom + NoteDrop.toPx()) }
                .width(wordsWidth),
        )
    }
}

/** The 3 dp outline drawn inside [rect], with a soft glow where the platform can draw one. */
private fun DrawScope.drawWindowOutline(rect: Rect, color: Color, glow: Color, alpha: Float) {
    val width = WindowStroke.toPx()
    // Inside the rect, as SwiftUI's strokeBorder.
    val inset = rect.deflate(width / 2f)
    val radius = (WindowRadius.toPx() - width / 2f).coerceAtLeast(0f)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = width
                this.color = color.opacity(alpha).toArgb()
                // Hardware-accelerated shadow layers on shapes need API 28.
                setShadowLayer(WindowGlow.toPx(), 0f, 0f, glow.opacity(alpha).toArgb())
            }
            canvas.nativeCanvas.drawRoundRect(inset.left, inset.top, inset.right, inset.bottom, radius, radius, paint)
        }
    } else {
        drawRoundRect(
            color.opacity(alpha),
            inset.topLeft,
            inset.size,
            CornerRadius(radius),
            style = Stroke(width),
        )
    }
}

/** The photo just taken, frozen in the window, with the tick at its top-right corner. */
@Composable
private fun FrozenPhoto(image: ImageBitmap, window: Rect, reduceMotion: Boolean) {
    // The photo fades in from a touch larger and its badge pops in, on one spring.
    val shown = remember(image) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(shown) {
        if (shown.value < 1f) shown.animateTo(1f, spring(PHOTO_DAMPING, springStiffness(PHOTO_RESPONSE)))
    }
    Image(
        image,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .placedIn { window }
            .graphicsLayer {
                val p = shown.value
                val scale = lerp(PHOTO_FROM_SCALE, 1f, p)
                scaleX = scale
                scaleY = scale
                alpha = p.coerceIn(0f, 1f)
            }
            .clip(RoundedCornerShape(WindowRadius))
            .a11yHidden(),
    )
    Box(Modifier.placedIn { window }.a11yHidden()) {
        Box(
            Modifier
                .centredAt { parent -> Offset(parent.width - CheckInset.toPx(), CheckInset.toPx()) }
                .graphicsLayer {
                    val p = shown.value
                    val scale = lerp(CHECK_FROM, 1f, p)
                    scaleX = scale
                    scaleY = scale
                    alpha = p.coerceIn(0f, 1f)
                },
        ) {
            CaptureCheckBadge(CheckSize)
        }
    }
}

/** The label on the window's edge: a dark capsule with an icon, white text and an accent border. */
@Composable
private fun CapturePillView(pill: CapturePill, reduceMotion: Boolean) {
    val colors = DeepIDVTheme.colors
    val label = when (pill) {
        is CapturePill.Document -> pill.label
        is CapturePill.Warning -> pill.label
        is CapturePill.Error -> pill.label
    }.resolve()
    val accent = when (pill) {
        is CapturePill.Document -> if (pill.confirmed) colors.success else Color.White
        is CapturePill.Warning -> colors.warning
        is CapturePill.Error -> colors.error
    }
    val spoken = when (pill) {
        is CapturePill.Document -> stringResource(
            if (pill.confirmed) R.string.deepidv_fmt_recognized else R.string.deepidv_fmt_checking,
            label,
        )
        else -> label
    }
    Row(
        modifier = Modifier
            .dropShadow(
                CapsuleShape,
                Shadow(
                    radius = PillShadowRadius,
                    color = Color.Black.copy(alpha = PILL_SHADOW_OPACITY),
                    offset = DpOffset(0.dp, PillShadowY),
                ),
            )
            .background(Color.Black.copy(alpha = PILL_FILL_OPACITY), CapsuleShape)
            .border(PillBorder, accent.opacity(PILL_BORDER_OPACITY), CapsuleShape)
            .padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp)
            .clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (pill) {
            is CapturePill.Document ->
                if (pill.confirmed) {
                    PillIcon(DeepIDVIcons.Verified, colors.success)
                } else {
                    PillSpinner(reduceMotion)
                }
            is CapturePill.Warning -> PillIcon(DeepIDVIcons.Warning, colors.warning)
            is CapturePill.Error -> PillIcon(DeepIDVIcons.Report, colors.error)
        }
        BasicText(
            label,
            style = DeepIDVTheme.typography.body(15.sp).copy(fontWeight = FontWeight.SemiBold, color = Color.White),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PillIcon(icon: ImageVector, tint: Color) {
    Image(icon, contentDescription = null, modifier = Modifier.size(PillIcon), colorFilter = ColorFilter.tint(tint))
}

/** A small white spinner: the classifier's first guess is still being checked. Still under reduce motion. */
@Composable
private fun PillSpinner(reduceMotion: Boolean) {
    val turn = if (reduceMotion) {
        null
    } else {
        rememberInfiniteTransition(label = "pillSpinner").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(SPINNER_MILLIS, easing = LinearEasing)),
            label = "pillSpinnerAngle",
        )
    }
    Box(Modifier.size(PillIcon), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(PillSpinner).graphicsLayer { rotationZ = turn?.value ?: 0f }) {
            val stroke = 2.dp.toPx()
            drawArc(
                Color.White,
                startAngle = 0f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
    }
}

/** Close and the progress bar at the top; help and the manual shutter at the bottom; inside the safe area. */
@Composable
private fun CaptureChrome(
    progress: CaptureProgress?,
    tone: ProgressTone,
    manualShutterVisible: Boolean,
    onManualCapture: () -> Unit,
    onCancel: (() -> Unit)?,
    onHelp: (() -> Unit)?,
    reduceMotion: Boolean,
) {
    val spacing = DeepIDVTheme.spacing
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = spacing.lg, vertical = spacing.md),
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = ChromeRow).align(Alignment.TopCenter)) {
            if (progress != null) {
                DeepIDVProgressBar(
                    progress = (progress as? CaptureProgress.Fill)?.fraction,
                    tone = tone,
                    modifier = Modifier.width(ProgressWidth).align(Alignment.Center),
                )
            }
            if (onCancel != null) {
                CaptureRoundButton(
                    icon = DeepIDVIcons.Close,
                    label = stringResource(R.string.deepidv_cancel),
                    onClick = onCancel,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }
        }
        CaptureManualShutter(
            visible = manualShutterVisible,
            onClick = onManualCapture,
            reduceMotion = reduceMotion,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        if (onHelp != null) {
            CaptureRoundButton(
                icon = DeepIDVIcons.HelpOutline,
                label = stringResource(R.string.deepidv_help_with_scanning),
                onClick = onHelp,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

/**
 * [photo] decoded off the main thread, subsampled so its longer side is at
 * most [maxSide] px; `null` while decoding, or when it cannot be read (the
 * window then freezes without it).
 */
@Composable
internal fun rememberDecodedPhoto(photo: FileInput?, maxSide: Int): ImageBitmap? {
    val decoded by produceState<ImageBitmap?>(null, photo, maxSide) {
        value = photo?.let { withContext(Dispatchers.Default) { decodePhoto(it, maxSide) } }
    }
    return decoded
}

private fun decodePhoto(photo: FileInput, maxSide: Int): ImageBitmap? = try {
    decodeSubsampled(photo, maxSide)
} catch (e: CancellationException) {
    // Defensive: nothing here suspends today, but a cancellation must never be swallowed.
    throw e
} catch (_: Exception) {
    // An unreadable file or a corrupt image: show the screen without the photo.
    null
}

private fun decodeSubsampled(photo: FileInput, maxSide: Int): ImageBitmap? {
    val bytes = when (photo) {
        is FileInput.Bytes -> photo.bytes
        is FileInput.File -> photo.file.readBytes()
        else -> null
    } ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > maxSide) sampleSize *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}
