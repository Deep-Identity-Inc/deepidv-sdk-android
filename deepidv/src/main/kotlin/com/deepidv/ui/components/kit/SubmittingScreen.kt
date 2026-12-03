package com.deepidv.ui.components.kit

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.R
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.headingSemantics
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.mergedTextBlock
import com.deepidv.ui.components.rememberReduceMotion
import com.deepidv.ui.theme.DeepIDVTheme
import kotlin.math.PI
import kotlin.math.sin

/** The ID photo is drawn at ID-1 card proportions (85.6 × 54 mm). */
internal val SubmittingPhotoWidth = 300.dp
internal val SubmittingPhotoHeight = (300 / 1.586).dp

private val PhotoBorder = 2.dp
private val PhotoShadowRadius = 18.dp
private val PhotoShadowOffset = DpOffset(0.dp, 10.dp)
private val SelfieSize = 92.dp
private val SelfieBorder = 4.dp
private val SelfieShadowRadius = 10.dp
private val SelfieShadowOffset = DpOffset(0.dp, 4.dp)
private val SelfieOverhang = 26.dp
private val ProgressWidth = 160.dp
private const val PHOTO_BORDER_OPACITY = 0.6f
private const val PHOTO_SHADOW_OPACITY = 0.18f
private const val SELFIE_SHADOW_OPACITY = 0.2f
private const val SWEEP_OPACITY = 0.35f
private const val SWEEP_BAND_FRACTION = 0.35f
private const val SWEEP_TRAVEL = 1.1
private const val SWEEP_PERIOD_SECONDS = 2.4

/**
 * Where the light band's centre sits, relative to the photo's centre, at
 * [seconds]: a sine that goes down and back up every 2.4 s, travelling
 * 1.1 × [height] end to end.
 */
internal fun submittingSweepOffset(seconds: Double, height: Float): Float {
    val phase = (sin(seconds * 2 * PI / SWEEP_PERIOD_SECONDS) + 1) / 2
    return ((phase - 0.5) * height * SWEEP_TRAVEL).toFloat()
}

/**
 * While photos are sent and checked: the ID just taken, with the selfie on its
 * corner and a light sweeping over them, so the wait shows what is happening.
 * Without a [document] it falls back to the working badge. There is no way to
 * cancel from here, as on iOS.
 *
 * The bitmaps are drawn as given: callers pass thumbnails decoded and
 * downsampled off the main thread, never full-resolution captures.
 */
@Composable
internal fun SubmittingScreen(
    document: ImageBitmap?,
    selfie: ImageBitmap?,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.deepidv_verifying_your_identity),
    message: String = stringResource(R.string.deepidv_securely_sending_your_photos),
) {
    val palette = DeepIDVTheme.palette
    val spacing = DeepIDVTheme.spacing
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(palette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .semantics { paneTitle = title },
    ) {
        val viewportHeight = maxHeight
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewportHeight)
                .padding(spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xl),
        ) {
            Spacer(Modifier.weight(1f))
            if (document != null) {
                Photos(document, selfie)
            } else {
                WorkingBadge(DeepIDVIcons.Badge)
            }
            Column(
                Modifier
                    .mergedTextBlock()
                    .semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                BasicText(
                    title,
                    modifier = Modifier.headingSemantics(),
                    style = DeepIDVTheme.typography.heading(28.sp).copy(
                        fontWeight = FontWeight.SemiBold,
                        color = palette.text,
                        textAlign = TextAlign.Center,
                    ),
                )
                BasicText(
                    message,
                    style = DeepIDVTheme.typography.body(17.sp).copy(
                        color = palette.secondaryText,
                        textAlign = TextAlign.Center,
                    ),
                )
            }
            DeepIDVProgressBar(null, ProgressTone.ACTIVE, Modifier.width(ProgressWidth), track = palette.cardLine)
            Spacer(Modifier.weight(1f))
            SecureNote()
        }
    }
}

/** The ID with the selfie overhanging its bottom-end corner. Decoration only. */
@Composable
private fun Photos(document: ImageBitmap, selfie: ImageBitmap?) {
    val primary = DeepIDVTheme.colors.primary
    val shape = RoundedCornerShape(DeepIDVTheme.cardRadius)
    val sweepSeconds = rememberSweepClock()
    // The band fades to the primary colour at zero alpha, not to transparent
    // black, so its edges don't darken the photo.
    val sweepColors = listOf(primary.opacity(0f), primary.opacity(SWEEP_OPACITY), primary.opacity(0f))
    Box(
        Modifier
            .padding(end = if (selfie != null) SelfieOverhang else 0.dp, bottom = if (selfie != null) SelfieOverhang else 0.dp)
            .a11yHidden(),
        contentAlignment = Alignment.BottomEnd,
    ) {
        Image(
            document,
            contentDescription = null,
            modifier = Modifier
                .size(SubmittingPhotoWidth, SubmittingPhotoHeight)
                .dropShadow(
                    shape,
                    Shadow(
                        radius = PhotoShadowRadius,
                        color = Color.Black.opacity(PHOTO_SHADOW_OPACITY),
                        offset = PhotoShadowOffset,
                    ),
                )
                .clip(shape)
                .drawWithContent {
                    drawContent()
                    val seconds = sweepSeconds?.value ?: return@drawWithContent
                    val band = size.height * SWEEP_BAND_FRACTION
                    val top = (size.height - band) / 2 + submittingSweepOffset(seconds, size.height)
                    drawRect(
                        Brush.verticalGradient(sweepColors, startY = top, endY = top + band),
                        topLeft = Offset(0f, top),
                        size = Size(size.width, band),
                    )
                }
                .border(PhotoBorder, primary.opacity(PHOTO_BORDER_OPACITY), shape),
            contentScale = ContentScale.Crop,
        )
        if (selfie != null) {
            Image(
                selfie,
                contentDescription = null,
                modifier = Modifier
                    .offset(SelfieOverhang, SelfieOverhang)
                    .size(SelfieSize)
                    .dropShadow(
                        CircleShape,
                        Shadow(
                            radius = SelfieShadowRadius,
                            color = Color.Black.opacity(SELFIE_SHADOW_OPACITY),
                            offset = SelfieShadowOffset,
                        ),
                    )
                    .clip(CircleShape)
                    .border(SelfieBorder, DeepIDVTheme.palette.background, CircleShape),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/**
 * Seconds since the sweep started, ticking every frame and read only while
 * drawing, so it redraws without recomposing. `null` under reduce motion: no sweep.
 */
@Composable
private fun rememberSweepClock(): State<Double>? {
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
