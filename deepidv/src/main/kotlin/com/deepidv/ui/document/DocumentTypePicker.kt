package com.deepidv.ui.document

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.DeepIDVLanguage
import com.deepidv.DocumentType
import com.deepidv.ui.capture.CaptureCloseButton
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.theme.DeepIDVTheme

/** The label shown on a document's card. */
internal fun DocumentType.pickerTitle(): String = when (this) {
    DocumentType.PASSPORT -> "Passport"
    DocumentType.ID_CARD -> "ID card"
    DocumentType.DRIVERS_LICENSE -> "Driver's license"
    DocumentType.AUTO -> "Any document"
}

/**
 * Asks which document is about to be scanned.
 *
 * The choice is not just a label on the request: it decides whether the capture
 * flow collects one side or two, so it has to be made before the camera opens
 * rather than inferred from the image afterwards.
 *
 * @param onSelect invoked with the chosen type when Continue is pressed.
 * @param language the language of the screen's text; `null` keeps the enclosing
 *   SDK screen's, else follows the device. Because this screen takes no client,
 *   pass your `DeepIDVConfig.language` here. Setting it per screen (or per
 *   client) is an intentional deviation from iOS, where the last client created
 *   sets the language for every SDK view.
 */
@Composable
fun DocumentTypePicker(
    onSelect: (DocumentType) -> Unit,
    modifier: Modifier = Modifier,
    language: DeepIDVLanguage? = null,
) {
    DocumentTypePicker(
        availableTypes = DocumentType.pickable,
        heading = "Select your verification method",
        onSelect = onSelect,
        modifier = modifier,
        language = language,
    )
}

/**
 * The picker with its copy and its options opened up.
 *
 * Used by the guided flow, which shows the same screen as its first step and may
 * want a different heading or a way back out of it.
 */
@Composable
internal fun DocumentTypePicker(
    availableTypes: List<DocumentType>,
    heading: String,
    onSelect: (DocumentType) -> Unit,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
    language: DeepIDVLanguage? = null,
) {
    var selected by remember { mutableStateOf<DocumentType?>(null) }

    DeepIDVScreenRoot(language = language) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(DeepIDVTheme.colors.grey.s100)
                .padding(DeepIDVTheme.spacing.lg),
            verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.lg),
        ) {
            if (onCancel != null) {
                CaptureCloseButton(onCancel = onCancel)
            }

            BasicText(
                text = heading,
                style = DeepIDVTheme.typography.heading().copy(
                    color = DeepIDVTheme.colors.grey.s800,
                ),
            )

            // Three options at most, so the rows are laid out directly rather
            // than through a lazy grid that would only add scrolling machinery.
            Column(verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.md)) {
                availableTypes.chunked(2).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.md),
                    ) {
                        row.forEach { type ->
                            DocumentTypeCard(
                                type = type,
                                isSelected = type == selected,
                                onClick = { selected = type },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        // Keeps a lone card in an odd final row at half width
                        // instead of letting it stretch across the screen.
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            val choice = selected
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (choice != null) {
                            DeepIDVTheme.colors.primary
                        } else {
                            DeepIDVTheme.colors.grey.s300
                        },
                    )
                    .clickable(enabled = choice != null) { choice?.let(onSelect) }
                    .padding(vertical = DeepIDVTheme.spacing.md),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = "Continue",
                    style = DeepIDVTheme.typography.button(16.sp).copy(
                        color = if (choice != null) Color.White else DeepIDVTheme.colors.grey.s500,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        }
    }
}

@Composable
private fun DocumentTypeCard(
    type: DocumentType,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val outline = if (isSelected) DeepIDVTheme.colors.primary else DeepIDVTheme.colors.grey.s300
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(DeepIDVTheme.colors.grey.s50)
            .border(if (isSelected) 2.dp else 1.dp, outline, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(DeepIDVTheme.spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DeepIDVTheme.spacing.sm),
    ) {
        Canvas(Modifier.size(48.dp)) {
            drawDocumentGlyph(type, outline)
        }
        BasicText(
            text = type.pickerTitle(),
            style = DeepIDVTheme.typography.body(14.sp).copy(
                color = DeepIDVTheme.colors.grey.s800,
                textAlign = TextAlign.Center,
            ),
        )
    }
}

/**
 * Draws a rough outline of each document.
 *
 * Line art rather than bundled assets: three shapes at one size do not justify
 * shipping drawables, and vectors drawn from the theme's colours restyle with it.
 */
private fun DrawScope.drawDocumentGlyph(type: DocumentType, color: Color) {
    val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
    val corner = CornerRadius(3.dp.toPx())

    when (type) {
        DocumentType.PASSPORT -> {
            val body = Size(size.width * 0.62f, size.height * 0.82f)
            val topLeft = Offset((size.width - body.width) / 2f, (size.height - body.height) / 2f)
            drawRoundRect(color, topLeft, body, corner, style = stroke)
            drawCircle(
                color = color,
                radius = body.width * 0.2f,
                center = Offset(size.width / 2f, topLeft.y + body.height * 0.38f),
                style = stroke,
            )
            drawLine(
                color,
                Offset(topLeft.x + body.width * 0.2f, topLeft.y + body.height * 0.74f),
                Offset(topLeft.x + body.width * 0.8f, topLeft.y + body.height * 0.74f),
                stroke.width,
                stroke.cap,
            )
        }

        else -> {
            val body = Size(size.width * 0.9f, size.width * 0.9f / 1.586f)
            val topLeft = Offset((size.width - body.width) / 2f, (size.height - body.height) / 2f)
            drawRoundRect(color, topLeft, body, corner, style = stroke)
            drawCircle(
                color = color,
                radius = body.height * 0.19f,
                center = Offset(topLeft.x + body.width * 0.26f, topLeft.y + body.height * 0.45f),
                style = stroke,
            )
            listOf(0.36f, 0.56f, 0.76f).forEach { fraction ->
                drawLine(
                    color,
                    Offset(topLeft.x + body.width * 0.5f, topLeft.y + body.height * fraction),
                    Offset(topLeft.x + body.width * 0.84f, topLeft.y + body.height * fraction),
                    stroke.width,
                    stroke.cap,
                )
            }
        }
    }
}
