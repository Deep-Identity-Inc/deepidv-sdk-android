package com.deepidv.ui.capture.document

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deepidv.R
import com.deepidv.ui.capture.layout.CaptureCopy
import com.deepidv.ui.capture.layout.instructionDescription
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.headingSemantics
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.DeepIDVProgressBar
import com.deepidv.ui.components.kit.PrimaryButton
import com.deepidv.ui.components.kit.ProgressTone
import com.deepidv.ui.components.kit.SuccessBadge
import com.deepidv.ui.components.kit.opacity
import com.deepidv.ui.components.rememberReduceMotion
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVPalette
import com.deepidv.ui.theme.DeepIDVTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/*
 * The full screens of a document capture, between and after the camera:
 * turning the card over, done (or analysing), and the tips sheet. Ported from
 * iOS `CaptureScreens`. They follow the host's light or dark appearance; the
 * camera screen itself is always dark. Camera access off is Phase 2's
 * `CameraPermissionScreen`.
 */

// Flip (iOS CaptureScreens.Flip / FlipIllustration).
private const val FLIP_PERIOD = 3.6
private const val ARROW_DEGREES_PER_SECOND = 40.0
private val FlipTitleSize = 26.sp
private val ScreenSubtitleSize = 16.sp
private val FlipIllustrationSize = 300.dp
private val CardWidth = 190.dp
private val CardHeight = 120.dp
private const val CARD_CAMERA_DISTANCE = 12f
private val CardRadius = 12.dp
private val CardBorder = 1.5.dp
private const val CARD_SHADOW_OPACITY = 0.18f
private val CardShadowRadius = 16.dp
private val CardShadowY = 10.dp
private val ArrowStroke = 4.dp
private val ArrowInset = 6.dp
private const val ARROW_OPACITY = 0.9f
private const val ARROW_SWEEP = 120f
private const val ARROWHEAD_BACK = 9f
private const val ARROWHEAD_SPREAD = 0.9f

// Card faces (iOS CaptureScreens.CardFace / Barcode).
private val CardBand = 18.dp
private val CardPadding = 12.dp
private val PortraitWidth = 52.dp
private val PortraitHeight = 66.dp
private val PortraitRadius = 6.dp
private const val PORTRAIT_FILL_OPACITY = 0.14f
private const val PORTRAIT_INK_OPACITY = 0.55f
private val PortraitGlyph = 30.dp
private val LineHeight = 6.dp
private val FrontLineGap = 8.dp
private val BackPadding = 14.dp
private val BackLineGap = 10.dp
private val BarcodeHeight = 48.dp
private const val BARCODE_OPACITY = 0.8f
private const val BARCODE_ROWS = 3
private const val BARCODE_STEPS = 600
private const val BAR_MAX_WIDTH = 4f
private const val BAR_GAP = 1.5f
private const val SKIPPED_BAR_WIDTH = 2.5f
private val FrontLines = listOf(0.9f, 0.65f, 0.8f, 0.5f)
private val BackLines = listOf(0.7f, 0.45f)

// Done (iOS CaptureScreens.Done).
private val DoneTitleSize = 28.sp
private val DoneBadge = 72.dp
private val DoneSweepWidth = 160.dp
private val PhotoInset = 64.dp
private val PhotoMaxWidth = 460.dp
private val PhotoRadius = DocumentWindowLayout.RADIUS_DP.dp
private val PhotoBorder = 3.dp
private const val PHOTO_GLOW_OPACITY = 0.35f
private val PhotoGlowRadius = 18.dp
private val PhotoGlowY = 8.dp

// Help (iOS CaptureScreens.Help).
private val HelpMaxWidth = 560.dp
private val HelpTitleSize = 24.sp
private val TipDisc = 42.dp
private val TipIcon = 18.dp
private const val TIP_DISC_OPACITY = 0.12f
private val TipTitleSize = 17.sp
private val TipDetailSize = 15.sp
private val TipLineGap = 3.dp
private val SheetRadius = 20.dp

/**
 * The card's turn (degrees about its vertical axis) [seconds] into the loop: a
 * 3.6 s period holding the front for the first quarter, turning to the back
 * (smoothstep) in the second, holding the back in the third and turning on
 * round to the front in the last. iOS `FlipIllustration.cardAngle(at:)`.
 */
internal fun flipTurnAngle(seconds: Double): Float {
    val phase = (seconds % FLIP_PERIOD) / FLIP_PERIOD
    fun ease(x: Double) = x * x * (3 - 2 * x)
    val angle = when {
        phase < 0.25 -> 0.0
        phase < 0.5 -> 180 * ease((phase - 0.25) / 0.25)
        phase < 0.75 -> 180.0
        else -> 180 + 180 * ease((phase - 0.75) / 0.25)
    }
    return angle.toFloat()
}

/** The ring of arrows' turn (degrees) [seconds] into the loop: 40° a second. */
internal fun arrowRingAngle(seconds: Double): Float = (seconds * ARROW_DEGREES_PER_SECOND % 360).toFloat()

/**
 * The bars of the card's back, the same every time: iOS `Barcode`'s linear
 * congruential generator from [seed], one value per step for [count] steps. A
 * drawn bar is its width (1–4 pt) as a share of 4 pt; a step iOS leaves blank
 * is `0`.
 */
internal fun barcodeBars(seed: Int = 7, count: Int): List<Float> {
    var state = seed
    return List(count) {
        // UInt32 wrapping arithmetic, as iOS's &* and &+.
        state = state * 1_103_515_245 + 12_345
        val width = 1 + (state ushr 16) % 4
        if ((state ushr 20) % 3 != 0) width / BAR_MAX_WIDTH else 0f
    }
}

/** One row of the tips sheet. */
internal data class HelpTip(val icon: ImageVector, @StringRes val title: Int, @StringRes val detail: Int)

/** The tips for a quick scan, in iOS's order. */
internal val HelpTips: List<HelpTip> = listOf(
    HelpTip(DeepIDVIcons.WbSunny, R.string.deepidv_find_good_light, R.string.deepidv_bright_even_light_works_best),
    HelpTip(
        DeepIDVIcons.AutoAwesome,
        R.string.deepidv_avoid_glare,
        R.string.deepidv_tilt_your_id_away_from_lamps_and_windows,
    ),
    HelpTip(
        DeepIDVIcons.CenterFocusStrong,
        R.string.deepidv_fill_the_frame,
        R.string.deepidv_hold_your_id_close_so_its_edges_line_up_with_the_frame,
    ),
    HelpTip(
        DeepIDVIcons.PanTool,
        R.string.deepidv_hold_still,
        R.string.deepidv_the_photo_is_taken_automatically_once_your_id_is_steady,
    ),
    HelpTip(
        DeepIDVIcons.PhotoCamera,
        R.string.deepidv_still_stuck,
        R.string.deepidv_after_a_few_seconds_you_can_take_the_photo_yourself,
    ),
)

// Flip

/** "Now show the back": the words over a card turning inside a ring of arrows. */
@Composable
internal fun FlipScreen(copy: CaptureCopy, modifier: Modifier = Modifier) {
    val palette = DeepIDVTheme.palette
    val spacing = DeepIDVTheme.spacing
    Column(
        modifier
            .fillMaxSize()
            .background(palette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xl),
    ) {
        Spacer(Modifier.weight(1f))
        ScreenWords(copy, FlipTitleSize, palette)
        FlipIllustration(palette, Modifier.size(FlipIllustrationSize))
        Spacer(Modifier.weight(2f))
    }
}

/**
 * The title and subtitle, read as one heading. Not a live region: the flow's
 * one live region ([captureAnnouncement]) speaks them as the screen comes in.
 */
@Composable
private fun ScreenWords(copy: CaptureCopy, titleSize: TextUnit, palette: DeepIDVPalette) {
    val title = copy.title.resolve()
    val subtitle = copy.subtitle?.resolve()
    Column(
        Modifier.clearAndSetSemantics {
            contentDescription = instructionDescription(title, subtitle)
            heading()
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.sm),
    ) {
        BasicText(
            title,
            style = DeepIDVTheme.typography.heading(titleSize).copy(
                fontWeight = FontWeight.SemiBold,
                color = palette.text,
                textAlign = TextAlign.Center,
            ),
        )
        if (subtitle != null) {
            BasicText(
                subtitle,
                style = DeepIDVTheme.typography.body(ScreenSubtitleSize).copy(
                    color = palette.secondaryText,
                    textAlign = TextAlign.Center,
                ),
            )
        }
    }
}

/** A card that turns over and back inside a turning ring of arrows. Still under reduce motion. */
@Composable
private fun FlipIllustration(palette: DeepIDVPalette, modifier: Modifier = Modifier) {
    val clock = rememberLoopClock()
    val primary = DeepIDVTheme.colors.primary
    // The angles are read while drawing; only the face recomposes, when the
    // card passes edge-on.
    val back by remember(clock) {
        derivedStateOf { clock != null && showsBack(flipTurnAngle(clock.value)) }
    }
    Box(modifier.a11yHidden(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            rotate(clock?.value?.let(::arrowRingAngle) ?: 0f) {
                drawArrowRing(primary.opacity(ARROW_OPACITY))
            }
        }
        Box(
            Modifier
                .size(CardWidth, CardHeight)
                .graphicsLayer {
                    val angle = clock?.value?.let(::flipTurnAngle) ?: 0f
                    rotationY = angle
                    // The back face is drawn mirrored so it reads correctly once turned.
                    scaleX = if (showsBack(angle)) -1f else 1f
                    cameraDistance = CARD_CAMERA_DISTANCE * density
                }
                .dropShadow(
                    RoundedCornerShape(CardRadius),
                    Shadow(
                        radius = CardShadowRadius,
                        color = Color.Black.copy(alpha = CARD_SHADOW_OPACITY),
                        offset = DpOffset(0.dp, CardShadowY),
                    ),
                ),
        ) {
            CardFace(back, palette)
        }
    }
}

private fun showsBack(angle: Float): Boolean = cos(angle * PI / 180) < 0

/**
 * Seconds since the illustration appeared, ticking every frame; `null` under
 * reduce motion (the illustration stands still).
 */
@Composable
private fun rememberLoopClock(): State<Double>? {
    if (rememberReduceMotion()) return null
    val seconds = remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now -> seconds.doubleValue = (now - start) / 1_000_000_000.0 }
        }
    }
    return seconds
}

/** Two 120° arcs chasing each other round a circle, each with an arrowhead at its end. iOS `ArrowRing`. */
private fun DrawScope.drawArrowRing(color: Color) {
    val center = this.center
    val radius = min(size.width, size.height) / 2 - ArrowInset.toPx()
    val circle = Rect(center, radius)
    val path = Path()
    fun at(degrees: Float): Offset {
        val r = degrees * PI / 180
        return Offset(center.x + radius * cos(r).toFloat(), center.y + radius * sin(r).toFloat())
    }
    for (start in listOf(200f, 20f)) {
        val end = start + ARROW_SWEEP
        path.arcTo(circle, start, ARROW_SWEEP, forceMoveTo = true)
        // An arrowhead at the arc's end, pointing along it.
        val tip = at(end)
        val base = at(end - ARROWHEAD_BACK)
        val dx = tip.x - base.x
        val dy = tip.y - base.y
        path.moveTo(base.x - dy * ARROWHEAD_SPREAD, base.y + dx * ARROWHEAD_SPREAD)
        path.lineTo(tip.x, tip.y)
        path.lineTo(base.x + dy * ARROWHEAD_SPREAD, base.y - dx * ARROWHEAD_SPREAD)
    }
    drawPath(path, color, style = Stroke(ArrowStroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** A plain ID card: the front (photo and lines) or the back (barcode). Drawn at 190 × 120 dp; the type picker shows it at 0.4. */
@Composable
internal fun CardFace(back: Boolean, palette: DeepIDVPalette) {
    val shape = RoundedCornerShape(CardRadius)
    Box(
        Modifier
            .fillMaxSize()
            .clip(shape)
            .background(palette.card)
            .border(CardBorder, palette.cardLine, shape),
    ) {
        if (back) CardBack(palette) else CardFront(palette)
    }
}

@Composable
private fun CardFront(palette: DeepIDVPalette) {
    val primary = DeepIDVTheme.colors.primary
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(CardBand).background(primary))
        Row(Modifier.padding(CardPadding), horizontalArrangement = Arrangement.spacedBy(CardPadding)) {
            Box(
                Modifier
                    .size(PortraitWidth, PortraitHeight)
                    .background(primary.opacity(PORTRAIT_FILL_OPACITY), RoundedCornerShape(PortraitRadius)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(PortraitGlyph)) { drawPerson(primary.opacity(PORTRAIT_INK_OPACITY)) }
            }
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(FrontLineGap)) {
                FrontLines.forEach { CardLine(it, palette) }
            }
        }
    }
}

/** A head and shoulders, the stand-in for iOS's `person.fill`. */
private fun DrawScope.drawPerson(color: Color) {
    val w = size.width
    drawCircle(color, radius = w * 0.22f, center = Offset(w / 2, w * 0.28f))
    drawArc(
        color,
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = true,
        topLeft = Offset(w * 0.1f, w * 0.58f),
        size = Size(w * 0.8f, w * 0.8f),
    )
}

@Composable
private fun CardBack(palette: DeepIDVPalette) {
    val ink = palette.text.opacity(BARCODE_OPACITY)
    val bars = remember { barcodeBars(count = BARCODE_STEPS) }
    Column(Modifier.fillMaxSize().padding(BackPadding), verticalArrangement = Arrangement.spacedBy(BackLineGap)) {
        Canvas(Modifier.fillMaxWidth().height(BarcodeHeight)) { drawBarcode(bars, ink) }
        BackLines.forEach { CardLine(it, palette) }
    }
}

/** iOS `Barcode`: three rows of bars, in points, each row filled from the left until it is full. */
private fun DrawScope.drawBarcode(bars: List<Float>, color: Color) {
    val pt = 1.dp.toPx()
    val rowHeight = size.height / BARCODE_ROWS
    var step = 0
    for (row in 0 until BARCODE_ROWS) {
        var x = 0f
        while (x < size.width && step < bars.size) {
            val share = bars[step++]
            val width = if (share > 0f) share * BAR_MAX_WIDTH * pt else SKIPPED_BAR_WIDTH * pt
            if (share > 0f) {
                drawRect(
                    color,
                    topLeft = Offset(x, row * rowHeight + pt),
                    size = Size(min(width, size.width - x), rowHeight - 2 * pt),
                )
            }
            x += width + BAR_GAP * pt
        }
    }
}

@Composable
private fun CardLine(share: Float, palette: DeepIDVPalette) {
    Box(Modifier.fillMaxWidth(share).height(LineHeight).background(palette.cardLine, CircleShape))
}

// Done

/**
 * The last side is in: a tick, the words, and the photo in a green frame. With
 * [analyzing], a sweeping bar instead of the tick and a primary frame. The
 * photo is [guideAspect] (width ÷ height) wide, `min(W − 64 dp, 460 dp)`;
 * a card-coloured stand-in while [photo] decodes.
 */
@Composable
internal fun DoneScreen(
    copy: CaptureCopy,
    photo: ImageBitmap?,
    analyzing: Boolean,
    guideAspect: Float,
    modifier: Modifier = Modifier,
) {
    val palette = DeepIDVTheme.palette
    val colors = DeepIDVTheme.colors
    val spacing = DeepIDVTheme.spacing
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(palette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(spacing.lg),
    ) {
        val photoWidth = minOf(maxWidth - PhotoInset, PhotoMaxWidth).coerceAtLeast(0.dp)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.lg),
        ) {
            Spacer(Modifier.weight(1f))
            if (analyzing) {
                DeepIDVProgressBar(
                    progress = null,
                    tone = ProgressTone.ACTIVE,
                    track = palette.cardLine,
                    modifier = Modifier.width(DoneSweepWidth),
                )
            } else {
                Box(Modifier.a11yHidden()) { SuccessBadge(DoneBadge) }
            }
            ScreenWords(copy, DoneTitleSize, palette)
            val frame = if (analyzing) colors.primary else colors.success
            val shape = RoundedCornerShape(PhotoRadius)
            Box(
                Modifier
                    .padding(top = spacing.sm)
                    .size(photoWidth, photoWidth / guideAspect)
                    .dropShadow(
                        shape,
                        Shadow(
                            radius = PhotoGlowRadius,
                            color = frame.opacity(PHOTO_GLOW_OPACITY),
                            offset = DpOffset(0.dp, PhotoGlowY),
                        ),
                    )
                    .clip(shape)
                    .background(palette.card)
                    .border(PhotoBorder, frame, shape)
                    .a11yHidden(),
            ) {
                if (photo != null) {
                    Image(photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                }
            }
            Spacer(Modifier.weight(2f))
        }
    }
}

// Help

/**
 * Tips for a quick scan: a panel up from the bottom (at most 560 dp wide) with the five [HelpTips] and "Got it". Back, a tap on the scrim
 * and "Got it" all [onDismiss].
 */
@Composable
internal fun CaptureHelpSheet(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                // The dialog window dims what is behind; a tap there closes the sheet.
                .onTap(onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            CaptureHelpPanel(onDismiss)
        }
    }
}

/**
 * The panel [CaptureHelpSheet] shows in its dialog: the heading, the tips and
 * "Got it". Its own composable so it can be drawn outside a dialog window (the
 * documentation screenshots render it inside a device frame).
 */
@Composable
internal fun CaptureHelpPanel(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val palette = DeepIDVTheme.palette
    val spacing = DeepIDVTheme.spacing
    Column(
        modifier
            .widthIn(max = HelpMaxWidth)
            .fillMaxWidth()
            .background(palette.background, RoundedCornerShape(topStart = SheetRadius, topEnd = SheetRadius))
            // Taps on the panel stay on the panel.
            .onTap {}
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        BasicText(
            stringResource(R.string.deepidv_tips_for_a_quick_scan),
            modifier = Modifier.padding(top = spacing.lg).headingSemantics(),
            style = DeepIDVTheme.typography.heading(HelpTitleSize).copy(
                fontWeight = FontWeight.SemiBold,
                color = palette.text,
            ),
        )
        HelpTips.forEach { HelpTipRow(it, palette) }
        PrimaryButton(stringResource(R.string.deepidv_got_it), onDismiss, Modifier.fillMaxWidth())
    }
}

/** Calls [onTap] on a tap that nothing inside took. */
private fun Modifier.onTap(onTap: () -> Unit): Modifier = pointerInput(onTap) { detectTapGestures { onTap() } }

@Composable
private fun HelpTipRow(tip: HelpTip, palette: DeepIDVPalette) {
    val primary = DeepIDVTheme.colors.primary
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.md),
    ) {
        Box(
            Modifier.size(TipDisc).background(primary.opacity(TIP_DISC_OPACITY), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(tip.icon, contentDescription = null, modifier = Modifier.size(TipIcon), colorFilter = ColorFilter.tint(primary))
        }
        Column(verticalArrangement = Arrangement.spacedBy(TipLineGap)) {
            BasicText(
                stringResource(tip.title),
                style = DeepIDVTheme.typography.body(TipTitleSize).copy(
                    fontWeight = FontWeight.SemiBold,
                    color = palette.text,
                ),
            )
            BasicText(
                stringResource(tip.detail),
                style = DeepIDVTheme.typography.body(TipDetailSize).copy(color = palette.secondaryText),
            )
        }
    }
}
