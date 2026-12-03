package com.deepidv.ui.document

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.R
import com.deepidv.ui.components.rememberReduceMotion
import com.deepidv.ui.theme.DeepIDVTheme
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/** The advice pages shown before the camera opens. */
private val INTRO_PAGES = listOf(
    R.string.deepidv_place_your_valid_id_inside_the_frame,
    R.string.deepidv_hold_your_phone_steady,
    R.string.deepidv_make_sure_information_is_readable,
)

/** How long each page stays up before the next one takes over. */
private val PAGE_DURATION = 2_800.milliseconds

/**
 * A short carousel of capture advice, shown before the camera starts.
 *
 * It exists because the three things that make a scan fail — a cropped document,
 * a moving phone, a glared laminate — are all easier to prevent than to correct
 * once someone is already staring at a live preview and being told to adjust.
 *
 * Both buttons do the same thing. Skip is there for the second time through, not
 * as a different outcome.
 */
@Composable
internal fun DocumentScanIntro(onStart: () -> Unit, modifier: Modifier = Modifier) {
    // Auto-advance is motion. Someone who has turned animations off has asked
    // not to have the screen change under them, so the pages wait for a tap.
    val autoAdvance = !rememberReduceMotion()
    var page by remember { mutableIntStateOf(0) }

    LaunchedEffect(autoAdvance, page) {
        if (!autoAdvance || page >= INTRO_PAGES.lastIndex) return@LaunchedEffect
        delay(PAGE_DURATION)
        page++
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(DeepIDVTheme.colors.grey.s100)
            .padding(DeepIDVTheme.spacing.lg),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onStart)
                .padding(
                    horizontal = DeepIDVTheme.spacing.sm,
                    vertical = DeepIDVTheme.spacing.xs,
                ),
        ) {
            BasicText(
                text = stringResource(R.string.deepidv_skip),
                style = DeepIDVTheme.typography.button(14.sp).copy(
                    color = DeepIDVTheme.colors.grey.s600,
                ),
            )
        }

        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.lg),
        ) {
            Crossfade(targetState = page, label = "documentScanIntroPage") { current ->
                BasicText(
                    text = stringResource(INTRO_PAGES[current]),
                    style = DeepIDVTheme.typography.heading(22.sp).copy(
                        color = DeepIDVTheme.colors.grey.s800,
                        textAlign = TextAlign.Center,
                    ),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.xs)) {
                INTRO_PAGES.indices.forEach { index ->
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                if (index == page) {
                                    DeepIDVTheme.colors.primary
                                } else {
                                    DeepIDVTheme.colors.grey.s300
                                },
                            )
                            .clickable { page = index },
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(DeepIDVTheme.colors.primary)
                .clickable(onClick = onStart)
                .padding(vertical = DeepIDVTheme.spacing.md),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                text = stringResource(R.string.deepidv_continue),
                style = DeepIDVTheme.typography.button(16.sp).copy(
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
        }
    }
}
