package com.deepidv.ui.components.kit

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.R
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.theme.DeepIDVTheme

private val MinTouchTarget = 48.dp
private val PrimaryVerticalPadding = 16.dp
private val SecondaryVerticalPadding = 12.dp
private val CloseDiameter = 44.dp
private val CloseIconSize = 16.dp
private val CloseBorderWidth = 1.dp

/** The full-width primary button. */
@Composable
internal fun PrimaryButton(title: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = DeepIDVTheme.colors
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .pressStyle(onClick)
            .background(colors.primary, RoundedCornerShape(DeepIDVTheme.buttonRadius))
            .padding(vertical = PrimaryVerticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            title,
            style = DeepIDVTheme.typography.button(17.sp).copy(
                fontWeight = FontWeight.SemiBold,
                color = colors.onPrimary,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

/** A quiet text button under the primary one: "Cancel", "Close". */
@Composable
internal fun SecondaryButton(title: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .pressStyle(onClick)
            .padding(vertical = SecondaryVerticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            title,
            style = DeepIDVTheme.typography.button(16.sp).copy(
                fontWeight = FontWeight.Medium,
                color = DeepIDVTheme.palette.secondaryText,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

/**
 * The round close button at the top left of a light or dark screen: a 44 dp
 * circle centred in a 48 dp touch target.
 */
@Composable
internal fun CloseButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.deepidv_cancel),
) {
    val palette = DeepIDVTheme.palette
    Box(
        modifier
            .size(MinTouchTarget)
            .pressStyle(onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(CloseDiameter)
                .background(palette.card, CircleShape)
                .border(CloseBorderWidth, palette.cardLine, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                DeepIDVIcons.Close,
                contentDescription = null,
                modifier = Modifier.size(CloseIconSize),
                colorFilter = ColorFilter.tint(palette.text),
            )
        }
    }
}
