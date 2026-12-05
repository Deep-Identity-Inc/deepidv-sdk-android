package com.deepidv.ui.components.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The widest a Kit screen's column grows on tablets and landscape. */
internal val KitMaxContentWidth = 520.dp

/**
 * The frame every full-screen Kit screen draws in: [background] edge to edge,
 * content inside the safe-drawing insets, [title] as the TalkBack pane title,
 * and a centred column that scrolls when its content outgrows the screen.
 *
 * The column is at least the viewport's height, so `Modifier.weight` spacers in
 * [content] share the slack as they would on a fixed screen, and shrink to
 * nothing (letting the column scroll) at large font scales. It is at most
 * [maxContentWidth] wide (`null` for the full width) and padded by
 * [contentPadding]. [overlay] draws over the scrolling column, inside the
 * insets: a close button, an announcement region.
 */
@Composable
internal fun KitScreenScaffold(
    title: String,
    background: Color,
    contentPadding: Dp,
    modifier: Modifier = Modifier,
    maxContentWidth: Dp? = KitMaxContentWidth,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    overlay: @Composable BoxScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(background)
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
                    .then(if (maxContentWidth != null) Modifier.widthIn(max = maxContentWidth) else Modifier)
                    .fillMaxWidth()
                    .heightIn(min = viewportHeight)
                    .padding(contentPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = verticalArrangement,
                content = content,
            )
        }
        overlay()
    }
}
