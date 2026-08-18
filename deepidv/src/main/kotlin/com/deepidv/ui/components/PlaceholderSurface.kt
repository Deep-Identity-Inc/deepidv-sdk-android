package com.deepidv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.deepidv.ui.theme.DeepIDVTheme
import com.deepidv.ui.theme.DeepIDVThemeProvider

/**
 * The themed surface every step composable renders until its capture pipeline
 * lands.
 *
 * Shared rather than repeated per screen so the four placeholders cannot drift
 * apart, and so replacing one with a real capture flow is a local change.
 */
@Composable
internal fun PlaceholderSurface(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    DeepIDVThemeProvider {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(DeepIDVTheme.colors.grey.s100),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.padding(DeepIDVTheme.spacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.sm),
            ) {
                BasicText(
                    text = title,
                    style = DeepIDVTheme.typography
                        .heading()
                        .copy(
                            color = DeepIDVTheme.colors.grey.s800,
                            textAlign = TextAlign.Center,
                        ),
                )
                BasicText(
                    text = message,
                    style = DeepIDVTheme.typography
                        .body()
                        .copy(
                            color = DeepIDVTheme.colors.grey.s600,
                            textAlign = TextAlign.Center,
                        ),
                )
            }
        }
    }
}
