package com.deepidv.ui.components

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.withFrameNanos

/** Marks a title as a heading for screen-reader navigation. */
internal fun Modifier.headingSemantics(): Modifier = semantics { heading() }

/** Reads a block of texts as one focus stop. */
internal fun Modifier.mergedTextBlock(): Modifier = semantics(mergeDescendants = true) {}

/** Hides decoration from screen readers. */
internal fun Modifier.a11yHidden(): Modifier = clearAndSetSemantics {}

/** Whether the device has animations turned off system-wide. */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/**
 * Pending screen-reader announcement. Every [announce] bumps [generation], so
 * saying the same text twice is still two announcements.
 */
@Stable
internal class AnnouncementState {
    var pending: String? by mutableStateOf(null)
        private set
    var generation: Int by mutableIntStateOf(0)
        private set

    fun announce(text: String) {
        pending = text
        generation++
    }
}

@Composable
internal fun rememberAnnouncementState(): AnnouncementState = remember { AnnouncementState() }

/**
 * Invisible polite live region that speaks [AnnouncementState] text. The text
 * is cleared for one frame and then set again so identical text re-announces.
 * It is 1 dp rather than alpha 0 because TalkBack skips fully transparent nodes.
 */
@Composable
internal fun AnnouncementRegion(state: AnnouncementState) {
    var shown by remember { mutableStateOf("") }
    val generation = state.generation
    LaunchedEffect(generation) {
        if (generation == 0) return@LaunchedEffect
        shown = ""
        withFrameNanos {}
        shown = state.pending.orEmpty()
    }
    Box(
        Modifier
            .size(1.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = shown
            },
    )
}
