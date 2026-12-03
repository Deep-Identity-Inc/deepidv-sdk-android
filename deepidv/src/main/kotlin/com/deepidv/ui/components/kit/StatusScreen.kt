package com.deepidv.ui.components.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.ui.components.headingSemantics
import com.deepidv.ui.components.mergedTextBlock
import com.deepidv.ui.theme.DeepIDVTheme

private val MaxContentWidth = 520.dp
private val NoteHorizontalPadding = 14.dp
private val NoteVerticalPadding = 6.dp
private val NoteBorderWidth = 1.dp

/** One action under a status screen's words. */
internal data class StatusAction(val title: String, val run: () -> Unit)

/**
 * Every wait, result and error (iOS `Kit.StatusScreen`): a badge, a title, a
 * line or two, an optional [note] capsule and [content], and up to two actions
 * at the bottom. A close button sits at the top left when [onClose] is set.
 *
 * When the words outgrow the screen (large font scale) the whole column
 * scrolls, so the actions can always be reached.
 */
@Composable
internal fun StatusScreen(
    badge: StatusBadge,
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    note: String? = null,
    primary: StatusAction? = null,
    secondary: StatusAction? = null,
    onClose: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit = {},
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
                // A fixed xl plus an equal share of the slack: SwiftUI's Spacer(minLength: xl).
                Spacer(Modifier.height(spacing.xl))
                Spacer(Modifier.weight(1f))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(spacing.lg),
                ) {
                    BadgeView(badge)
                    Column(
                        Modifier.mergedTextBlock(),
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
                        if (message != null) {
                            BasicText(
                                message,
                                style = DeepIDVTheme.typography.body(17.sp).copy(
                                    color = palette.secondaryText,
                                    textAlign = TextAlign.Center,
                                ),
                            )
                        }
                    }
                    if (note != null) {
                        BasicText(
                            note,
                            modifier = Modifier
                                .background(palette.card, CircleShape)
                                .border(NoteBorderWidth, palette.cardLine, CircleShape)
                                .padding(horizontal = NoteHorizontalPadding, vertical = NoteVerticalPadding),
                            style = DeepIDVTheme.typography.body(14.sp).copy(
                                fontWeight = FontWeight.Medium,
                                color = palette.secondaryText,
                                textAlign = TextAlign.Center,
                            ),
                        )
                    }
                    content()
                }
                Spacer(Modifier.height(spacing.xl))
                Spacer(Modifier.weight(1f))
                if (primary != null || secondary != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        if (primary != null) PrimaryButton(primary.title, primary.run)
                        if (secondary != null) SecondaryButton(secondary.title, secondary.run)
                    }
                }
            }
        }
        if (onClose != null) {
            CloseButton(onClose, Modifier.align(Alignment.TopStart).padding(spacing.md))
        }
    }
}
