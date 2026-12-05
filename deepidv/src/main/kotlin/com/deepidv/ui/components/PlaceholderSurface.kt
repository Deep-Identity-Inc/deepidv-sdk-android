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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.deepidv.ui.theme.DeepIDVTheme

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
    DeepIDVScreenRoot {
        val palette = DeepIDVTheme.palette
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(palette.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.padding(DeepIDVTheme.spacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.sm),
            ) {
                BasicText(
                    text = title,
                    modifier = Modifier.headingSemantics(),
                    style = DeepIDVTheme.typography
                        .heading(28.sp)
                        .copy(
                            fontWeight = FontWeight.SemiBold,
                            color = palette.text,
                            textAlign = TextAlign.Center,
                        ),
                )
                BasicText(
                    text = message,
                    style = DeepIDVTheme.typography
                        .body(17.sp)
                        .copy(
                            color = palette.secondaryText,
                            textAlign = TextAlign.Center,
                        ),
                )
            }
        }
    }
}
