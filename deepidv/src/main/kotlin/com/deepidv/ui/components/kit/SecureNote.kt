package com.deepidv.ui.components.kit

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.deepidv.R
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.theme.DeepIDVTheme

private const val LOCK_ID = "lock"
private const val ON_CAMERA_OPACITY = 0.78f

/**
 * The lock, a no-break space and [text] as one run, so the lock wraps with the
 * first word instead of being left alone on a line by a wide font or a long
 * translation.
 */
internal fun secureNoteText(text: String): AnnotatedString = buildAnnotatedString {
    appendInlineContent(LOCK_ID)
    append('\u00A0')
    append(text)
}

/** The fixed security line: a lock and the encryption note. Over the camera it is white. */
@Composable
internal fun SecureNote(modifier: Modifier = Modifier, onCamera: Boolean = false) {
    val text = stringResource(R.string.deepidv_protected_by_triplelock_encryption_system)
    val color = if (onCamera) {
        DeepIDVTheme.colors.grey.s50.opacity(ON_CAMERA_OPACITY)
    } else {
        DeepIDVTheme.palette.secondaryText
    }
    val lock = InlineTextContent(Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
        Image(
            DeepIDVIcons.Lock,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            colorFilter = ColorFilter.tint(color),
        )
    }
    BasicText(
        secureNoteText(text),
        modifier = modifier.clearAndSetSemantics { contentDescription = text },
        style = DeepIDVTheme.typography.body(13.sp).copy(
            fontWeight = FontWeight.Medium,
            color = color,
            textAlign = TextAlign.Center,
        ),
        inlineContent = mapOf(LOCK_ID to lock),
    )
}
