package com.deepidv.ui.capture.face

import android.os.Build
import androidx.compose.animation.Animatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.deepidv.R
import com.deepidv.ui.capture.layout.CaptureCheckBadge
import com.deepidv.ui.capture.layout.CaptureRoundButton
import com.deepidv.ui.capture.layout.CaptureScrimColor
import com.deepidv.ui.capture.layout.capturePress
import com.deepidv.ui.capture.layout.drawCutoutScrim
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.ProgressTone
import com.deepidv.ui.components.kit.SecureNote
import com.deepidv.ui.components.kit.opacity
import com.deepidv.ui.components.kit.springStiffness
import com.deepidv.ui.components.rememberReduceMotion
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVTheme
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

// Oval geometry (iOS FaceCaptureOverlay.oval).
private const val OVAL_WIDTH_FRACTION = 0.7f
private const val OVAL_MAX_WIDTH_DP = 460f
private const val OVAL_ASPECT = 1.35f
private const val OVAL_MAX_HEIGHT_FRACTION = 0.64f
private const val OVAL_LIFT_DP = 12f

// Grow-in.
private const val GROW_FROM = 0.88f
private const val GROW_DELAY_MILLIS = 50L
private const val GROW_DAMPING = 0.85f
private const val GROW_RESPONSE = 0.7

// Oval stroke, glow, pulse and ring.
private val OvalStroke = 3.dp
private val OvalGlow = 14.dp
private const val GLOW_IDLE_OPACITY = 0.25f
private const val GLOW_OPACITY = 0.6f
private const val PULSE_MIN = 0.5f
private const val PULSE_MILLIS = 1100
private const val TONE_MILLIS = 300
private val RingStroke = 7.dp
private const val RING_MILLIS = 150

// Flash.
private const val FLASH_OPACITY = 0.6f
private const val FLASH_MILLIS = 150

// Captured photo and its badge.
private val CheckSize = 48.dp
private const val CHECK_X = 0.85f
private const val CHECK_Y = 0.1f
private const val CHECK_FROM = 0.4f
private const val CHECK_DAMPING = 0.7f
private const val CHECK_RESPONSE = 0.4

// Words.
private val InstructionLift = 64.dp
private val InstructionMaxWidth = 600.dp
private const val INSTRUCTION_MILLIS = 250
private const val SUBTITLE_OPACITY = 0.75f
private val TITLE_SIZE = 26.sp
private val SUBTITLE_SIZE = 16.sp
private const val MIN_TEXT_SCALE = 0.8f
private const val TEXT_SHADOW_OPACITY = 0.35f
private val TextShadowRadius = 8.dp
private val TextShadowY = 1.dp
private val NoteDrop = 36.dp

// Manual shutter.
private val ShutterSpacing = 10.dp
private val ShutterDisc = 62.dp
private val ShutterRing = 78.dp
private val ShutterRingStroke = 4.dp
private const val SHUTTER_MILLIS = 300
private const val HINT_FILL_OPACITY = 0.45f

/**
 * A head-shaped oval on a [width] x [height] px screen: 70% of the width up to
 * 460 dp, 1.35 times as tall up to 64% of the height, centred and 12 dp above
 * the middle. [scale] shrinks it about its centre, for the grow-in. Only the
 * look: the checks measure the face against the camera frame, not the oval.
 */
internal fun faceOval(width: Float, height: Float, density: Float, scale: Float = 1f): Rect {
    val base = min(width * OVAL_WIDTH_FRACTION, OVAL_MAX_WIDTH_DP * density)
    val w = base * scale
    val h = min(base * OVAL_ASPECT, height * OVAL_MAX_HEIGHT_FRACTION) * scale
    val left = (width - w) / 2f
    val top = (height - h) / 2f - OVAL_LIFT_DP * density
    return Rect(left, top, left + w, top + h)
}

/**
 * The ring round [oval] for [progress] (clamped to 0–1): it starts at
 * 12 o'clock and runs clockwise. A full lap is [segments] steps; no progress
 * is no points.
 */
internal fun ovalRingPoints(oval: Rect, progress: Float, segments: Int = 120): List<Offset> {
    val p = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
    if (p == 0f) return emptyList()
    val steps = ceil(p * segments).toInt().coerceAtLeast(1)
    val c = oval.center
    val rx = oval.width / 2f
    val ry = oval.height / 2f
    return List(steps + 1) { i ->
        val angle = 2.0 * PI * p * i / steps
        Offset(c.x + rx * sin(angle).toFloat(), c.y - ry * cos(angle).toFloat())
    }
}

private val HexColor = Regex("^#[0-9A-Fa-f]{6}$")

/** `#RRGGBB` as an opaque colour; anything else is null. */
internal fun parseHexColor(hex: String): Color? {
    if (!HexColor.matches(hex)) return null
    return Color(0xFF000000 or hex.substring(1).toLong(16))
}

/**
 * Whether the flash tint jumps straight to the next colour: only when there was
 * none before, so the first colour does not fade up from transparent black.
 */
internal fun flashTintSnaps(previous: Color): Boolean = previous.alpha == 0f

/** What a screen reader says for the instruction: the title, then the subtitle. */
internal fun instructionDescription(title: String, subtitle: String?): String =
    if (subtitle == null) title else "$title. $subtitle"

/** An ellipse filling its bounds. */
private val OvalShape = GenericShape { size, _ -> addOval(Rect(0f, 0f, size.width, size.height)) }

/**
 * Everything drawn over the front camera while a face is captured, for the
 * selfie and the liveness check: the darkened surround with an oval window, the
 * instruction above it, a ring that fills as the check progresses, the
 * encryption note below, and the close button. Ported from iOS
 * `FaceCaptureOverlay`, value for value, except the surround is a scrim
 * without the frosted blur (Compose cannot blur the preview underneath).
 *
 * Camera-free: plain values and callbacks. [flashColor] is the `#RRGGBB` the
 * whole screen shows during the light check; [progress] (0–1) draws the ring,
 * null draws none.
 */
@Composable
internal fun FaceCaptureOverlay(
    title: UiText,
    subtitle: UiText?,
    tone: ProgressTone,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    flashColor: String? = null,
    capturedImage: ImageBitmap? = null,
    manualShutterVisible: Boolean = false,
    onManualCapture: () -> Unit = {},
    onCancel: (() -> Unit)? = null,
) {
    val reduceMotion = rememberReduceMotion()
    Box(modifier.fillMaxSize()) {
        FaceCaptureSurface(title, subtitle, tone, progress, flashColor, capturedImage, reduceMotion)
        FaceCaptureChrome(manualShutterVisible, onManualCapture, onCancel, reduceMotion)
    }
}

/** The edge-to-edge drawing: scrim, flash, oval, ring, photo, words and note. */
@Composable
private fun FaceCaptureSurface(
    title: UiText,
    subtitle: UiText?,
    tone: ProgressTone,
    progress: Float?,
    flashColor: String?,
    capturedImage: ImageBitmap?,
    reduceMotion: Boolean,
) {
    val colors = DeepIDVTheme.colors
    val flashing = flashColor != null

    val grow = remember { Animatable(if (reduceMotion) 1f else GROW_FROM) }
    LaunchedEffect(Unit) {
        if (!reduceMotion) {
            delay(GROW_DELAY_MILLIS)
            grow.animateTo(1f, spring(GROW_DAMPING, springStiffness(GROW_RESPONSE)))
        }
    }

    val fadeSpec: AnimationSpec<Float> = if (reduceMotion) snap() else tween(FLASH_MILLIS)
    val surroundAlpha by animateFloatAsState(if (flashing) 0f else 1f, fadeSpec, label = "surround")
    val flashAlpha by animateFloatAsState(if (flashing) 1f else 0f, fadeSpec, label = "flash")
    // The last colour stays while the layer fades out.
    val lastFlash = remember { mutableStateOf(Color.Transparent) }
    flashColor?.let(::parseHexColor)?.let { lastFlash.value = it }
    // The first colour comes in as itself, not blended up from transparent black;
    // later colours blend into each other.
    val flashTint = remember { Animatable(Color.Transparent) }
    LaunchedEffect(lastFlash.value) {
        val target = lastFlash.value
        if (reduceMotion || flashTintSnaps(flashTint.value)) {
            flashTint.snapTo(target)
        } else {
            flashTint.animateTo(target, tween(FLASH_MILLIS))
        }
    }

    val toneColor by animateColorAsState(tone.color(colors), tween(TONE_MILLIS), label = "tone")
    val pulsing = tone == ProgressTone.IDLE && !reduceMotion
    val pulse = if (pulsing) {
        rememberInfiniteTransition(label = "ovalPulse").animateFloat(
            initialValue = 1f,
            targetValue = PULSE_MIN,
            animationSpec = infiniteRepeatable(tween(PULSE_MILLIS, easing = EaseInOut), RepeatMode.Reverse),
            label = "ovalPulseAlpha",
        )
    } else {
        null
    }
    val ring by animateFloatAsState(progress ?: 0f, tween(RING_MILLIS, easing = LinearEasing), label = "ring")

    // The photo fades in and its badge pops in on one spring.
    val hasPhoto = capturedImage != null
    val photoShown = remember(hasPhoto) { Animatable(if (reduceMotion || !hasPhoto) 1f else 0f) }
    LaunchedEffect(photoShown) {
        if (photoShown.value < 1f) photoShown.animateTo(1f, spring(CHECK_DAMPING, springStiffness(CHECK_RESPONSE)))
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        // Read at draw and placement time, so the grow-in never recomposes.
        val oval = { faceOval(widthPx, heightPx, density.density, grow.value) }
        val wordsWidth = minOf(maxWidth - DeepIDVTheme.spacing.lg * 2, InstructionMaxWidth).coerceAtLeast(0.dp)

        Canvas(Modifier.fillMaxSize().a11yHidden()) {
            val rect = oval()
            if (surroundAlpha > 0f) {
                drawCutoutScrim(rect, oval = true, cornerRadius = 0f, color = CaptureScrimColor.opacity(surroundAlpha))
            }
            if (flashAlpha > 0f) {
                // Before the snap lands (one frame), draw the target itself.
                val tint = flashTint.value.takeUnless(::flashTintSnaps) ?: lastFlash.value
                drawRect(tint.copy(alpha = FLASH_OPACITY * flashAlpha))
            }
        }

        if (capturedImage != null) CapturedPhoto(capturedImage, oval, photoShown::value)

        Canvas(Modifier.fillMaxSize().a11yHidden()) {
            val rect = oval()
            val stroke = if (flashing) Color.White else toneColor
            val glow = stroke.opacity(if (tone == ProgressTone.IDLE) GLOW_IDLE_OPACITY else GLOW_OPACITY)
            drawOvalOutline(rect, stroke, glow, alpha = pulse?.value ?: 1f)
            if (progress != null) {
                drawRing(ovalRingPoints(rect, ring), if (flashing) Color.White else colors.success)
            }
        }

        if (capturedImage != null) CapturedCheck(oval, photoShown::value)

        Instruction(
            title = title,
            subtitle = subtitle,
            reduceMotion = reduceMotion,
            modifier = Modifier
                .centredAt { oval().let { Offset(it.center.x, it.top - InstructionLift.toPx()) } }
                .width(wordsWidth),
        )

        SecureNote(
            onCamera = true,
            modifier = Modifier
                .centredAt { oval().let { Offset(it.center.x, it.bottom + NoteDrop.toPx()) } }
                .width(wordsWidth)
                .graphicsLayer { alpha = surroundAlpha },
        )
    }
}

/** The 3 dp outline drawn inside [rect], with a soft glow where the platform can draw one. */
private fun DrawScope.drawOvalOutline(rect: Rect, color: Color, glow: Color, alpha: Float) {
    val width = OvalStroke.toPx()
    // Inside the rect, as SwiftUI's strokeBorder.
    val inset = rect.deflate(width / 2f)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = width
                this.color = color.opacity(alpha).toArgb()
                // Hardware-accelerated shadow layers on shapes need API 28.
                setShadowLayer(OvalGlow.toPx(), 0f, 0f, glow.opacity(alpha).toArgb())
            }
            canvas.nativeCanvas.drawOval(inset.left, inset.top, inset.right, inset.bottom, paint)
        }
    } else {
        drawOval(color.opacity(alpha), inset.topLeft, inset.size, style = Stroke(width))
    }
}

/** The progress ring: a 7 dp round-capped line through [points]. */
private fun DrawScope.drawRing(points: List<Offset>, color: Color) {
    if (points.size < 2) return
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    }
    drawPath(path, color, style = Stroke(RingStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The photo just taken, frozen in the oval. */
@Composable
private fun CapturedPhoto(image: ImageBitmap, oval: () -> Rect, shown: () -> Float) {
    Image(
        image,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .placedIn(oval)
            .graphicsLayer { alpha = shown().coerceIn(0f, 1f) }
            .clip(OvalShape)
            .a11yHidden(),
    )
}

/** The check badge at the oval's top right, scaling in from 0.4 over the outline. */
@Composable
private fun CapturedCheck(oval: () -> Rect, shown: () -> Float) {
    Box(Modifier.placedIn(oval).a11yHidden()) {
        Box(
            Modifier
                .centredAt { parent -> Offset(parent.width * CHECK_X, parent.height * CHECK_Y) }
                .graphicsLayer {
                    val p = shown()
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

/** The title and subtitle above the oval, crossfading when they change, read out politely. */
@Composable
private fun Instruction(title: UiText, subtitle: UiText?, reduceMotion: Boolean, modifier: Modifier) {
    val colors = DeepIDVTheme.colors
    val typography = DeepIDVTheme.typography
    val density = LocalDensity.current
    val shadow = with(density) {
        Shadow(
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
        // Only the target words are exposed, so a crossfade never reads old and new together.
        modifier = modifier.clearAndSetSemantics {
            contentDescription = instructionDescription(words.first, words.second)
            liveRegion = LiveRegionMode.Polite
        },
    ) { (titleText, subtitleText) ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.sm),
        ) {
            BasicText(
                titleText,
                style = typography.heading(TITLE_SIZE).copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.grey.s50,
                    textAlign = TextAlign.Center,
                    shadow = shadow,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                autoSize = shrinkToFit(TITLE_SIZE),
            )
            if (subtitleText != null) {
                BasicText(
                    subtitleText,
                    style = typography.body(SUBTITLE_SIZE).copy(
                        color = colors.grey.s50.opacity(SUBTITLE_OPACITY),
                        textAlign = TextAlign.Center,
                        shadow = shadow,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = shrinkToFit(SUBTITLE_SIZE),
                )
            }
        }
    }
}

/** Shrinks to at most 80% of [size] to fit two lines, as iOS `minimumScaleFactor(0.8)`. */
private fun shrinkToFit(size: TextUnit): TextAutoSize =
    TextAutoSize.StepBased(minFontSize = size * MIN_TEXT_SCALE, maxFontSize = size)

/** The close button and the manual shutter, inside the safe area. */
@Composable
private fun FaceCaptureChrome(
    manualShutterVisible: Boolean,
    onManualCapture: () -> Unit,
    onCancel: (() -> Unit)?,
    reduceMotion: Boolean,
) {
    val colors = DeepIDVTheme.colors
    val spacing = DeepIDVTheme.spacing
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = spacing.lg, vertical = spacing.md),
    ) {
        if (onCancel != null) {
            CaptureRoundButton(
                icon = DeepIDVIcons.Close,
                label = stringResource(R.string.deepidv_cancel),
                onClick = onCancel,
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
        AnimatedVisibility(
            visible = manualShutterVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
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
                        .background(Color.Black.copy(alpha = HINT_FILL_OPACITY), RoundedCornerShape(percent = 50))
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
                        .capturePress(onManualCapture)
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
}

/**
 * Places the content (at its own size) so its centre sits at [center], in the
 * parent's px coordinates. The point is read at placement time, so an animated
 * oval moves the content without recomposing it.
 */
private fun Modifier.centredAt(center: Density.(parent: Size) -> Offset): Modifier =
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
private fun Modifier.placedIn(rect: () -> Rect): Modifier =
    layout { measurable, constraints ->
        val r = rect()
        val placeable = measurable.measure(
            Constraints.fixed(r.width.roundToInt().coerceAtLeast(0), r.height.roundToInt().coerceAtLeast(0)),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(r.left.roundToInt(), r.top.roundToInt())
        }
    }
