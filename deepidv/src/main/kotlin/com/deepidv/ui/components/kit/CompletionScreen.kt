package com.deepidv.ui.components.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.deepidv.R
import com.deepidv.ui.components.AnnouncementRegion
import com.deepidv.ui.components.DeepIDVHaptic
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.headingSemantics
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.mergedTextBlock
import com.deepidv.ui.components.rememberAnnouncementState
import com.deepidv.ui.components.rememberHaptics
import com.deepidv.ui.components.rememberReduceMotion
import com.deepidv.ui.theme.DeepIDVTheme
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

private val MaxContentWidth = 520.dp
private val BadgeFrameHeight = 180.dp
private val BadgeSize = 112.dp
private val RingStroke = 2.dp
private val CountdownHeight = 3.dp
private const val RING_OPACITY = 0.35f
private const val RING_END_SCALE = 1.6f
private const val RING_MILLIS = 1100
private const val RING_DELAY_MILLIS = 200
private const val COUNTDOWN_OPACITY = 0.6f

/** How long the completion screen stays before closing on its own (iOS `autoCloseAfter`). */
internal val CompletionAutoClose: Duration = 3.seconds

/** Runs [action] the first time it is invoked and never again, from any thread. */
internal class OnceAction(private val action: () -> Unit) {
    private val fired = AtomicBoolean(false)

    operator fun invoke() {
        if (fired.compareAndSet(false, true)) action()
    }
}

/**
 * The last screen of a submitted run: a neutral thank-you that says the
 * details were received, never whether they passed. A paper plane settles in
 * with one soft ring; the screen closes itself after [CompletionAutoClose], or
 * when "Done" is tapped. [onDone] runs once, whichever comes first.
 */
@Composable
internal fun CompletionScreen(
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.deepidv_thanks_youre_done),
    message: String = stringResource(R.string.deepidv_weve_received_your_details),
) {
    val colors = DeepIDVTheme.colors
    val palette = DeepIDVTheme.palette
    val spacing = DeepIDVTheme.spacing
    val reduceMotion = rememberReduceMotion()
    val haptics = rememberHaptics()
    val announcements = rememberAnnouncementState()
    val currentOnDone by rememberUpdatedState(onDone)
    val done = remember { OnceAction { currentOnDone() } }
    val ring = remember { Animatable(0f) }
    val countdown = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        haptics(DeepIDVHaptic.SOFT)
        announcements.announce("$title. $message")
    }
    LaunchedEffect(Unit) {
        if (!reduceMotion) {
            ring.animateTo(1f, tween(RING_MILLIS, RING_DELAY_MILLIS, EaseOut))
        }
    }
    LaunchedEffect(Unit) {
        countdown.animateTo(1f, tween(CompletionAutoClose.inWholeMilliseconds.toInt(), easing = LinearEasing))
    }
    LaunchedEffect(Unit) {
        delay(CompletionAutoClose)
        done()
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(palette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .semantics { paneTitle = title },
    ) {
        val viewportHeight = maxHeight
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier
                    .widthIn(max = MaxContentWidth)
                    .fillMaxWidth()
                    .heightIn(min = viewportHeight)
                    .padding(spacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.weight(1f))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(spacing.lg),
                ) {
                    Box(Modifier.height(BadgeFrameHeight), contentAlignment = Alignment.Center) {
                        Spacer(
                            Modifier
                                .size(BadgeSize)
                                .graphicsLayer {
                                    val p = ring.value
                                    val scale = lerp(1f, RING_END_SCALE, p)
                                    scaleX = scale
                                    scaleY = scale
                                    alpha = (1f - p).coerceIn(0f, 1f)
                                }
                                .border(RingStroke, colors.primary.opacity(RING_OPACITY), CircleShape)
                                .a11yHidden(),
                        )
                        SymbolBadge(DeepIDVIcons.Send, colors.primary, colors.onPrimary, BadgeSize)
                    }
                    Column(
                        Modifier.mergedTextBlock(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    ) {
                        BasicText(
                            title,
                            modifier = Modifier.headingSemantics(),
                            style = DeepIDVTheme.typography.heading(32.sp).copy(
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
                    SecureNote(Modifier.padding(top = spacing.xs))
                }
                Spacer(Modifier.weight(1f))
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    PrimaryButton(stringResource(R.string.deepidv_done), { done() })
                    // Drains as the screen closes itself.
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.xl)
                            .height(CountdownHeight)
                            .a11yHidden()
                            .drawBehind {
                                val radius = CornerRadius(size.height / 2)
                                drawRoundRect(palette.cardLine, cornerRadius = radius)
                                drawRoundRect(
                                    colors.primary.opacity(COUNTDOWN_OPACITY),
                                    size = Size(size.width * (1f - countdown.value), size.height),
                                    cornerRadius = radius,
                                )
                            },
                    )
                }
            }
        }
        AnnouncementRegion(announcements)
    }
}
