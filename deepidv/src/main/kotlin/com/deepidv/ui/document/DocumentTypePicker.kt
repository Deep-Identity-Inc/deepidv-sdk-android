package com.deepidv.ui.document

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deepidv.DeepIDVLanguage
import com.deepidv.DocumentType
import com.deepidv.R
import com.deepidv.ui.capture.document.CardFace
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.a11yHidden
import com.deepidv.ui.components.headingSemantics
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.CloseButton
import com.deepidv.ui.components.kit.KitScreenScaffold
import com.deepidv.ui.components.kit.SecureNote
import com.deepidv.ui.components.kit.opacity
import com.deepidv.ui.components.kit.pressStyle
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.localization.resolve
import com.deepidv.ui.theme.DeepIDVPalette
import com.deepidv.ui.theme.DeepIDVTheme

/** The user-facing name of each type. iOS `DocumentTypePicker.title(for:)`. */
internal fun DocumentType.pickerTitle(): UiText = UiText.Res(
    when (this) {
        DocumentType.PASSPORT -> R.string.deepidv_passport
        DocumentType.ID_CARD -> R.string.deepidv_id_card
        DocumentType.DRIVERS_LICENSE -> R.string.deepidv_drivers_license
        DocumentType.AUTO -> R.string.deepidv_automatic
    },
)

/** The line under each type's name. iOS `DocumentTypePicker.detail(for:)`. */
internal fun DocumentType.pickerDetail(): UiText = UiText.Res(
    when (this) {
        DocumentType.PASSPORT -> R.string.deepidv_scan_the_photo_page
        DocumentType.ID_CARD -> R.string.deepidv_government_issued_photo_id
        DocumentType.DRIVERS_LICENSE -> R.string.deepidv_issued_by_a_province_or_state
        DocumentType.AUTO -> R.string.deepidv_any_photo_id
    },
)

/**
 * Asks which document is about to be scanned: Passport, ID card or Driver's
 * license, as a list of rows. A tap on a row picks it.
 *
 * The choice decides whether the capture flow collects one side or two, so it
 * has to be made before the camera opens; AUTO, which has no fixed side count,
 * is never offered here.
 *
 * @param onSelect invoked with the type as soon as its row is tapped.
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
    // The heading resolves inside the root so it follows [language].
    DeepIDVScreenRoot(language = language) {
        DocumentTypePicker(
            availableTypes = DocumentType.pickable,
            heading = stringResource(R.string.deepidv_which_id_will_you_use),
            onSelect = onSelect,
            modifier = modifier,
        )
    }
}

/**
 * The picker with its options and heading opened up, for the guided flows: the
 * workflow narrows the options to what the server accepts and may offer a way
 * out ([onCancel], a close button at the top start).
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
        val palette = DeepIDVTheme.palette
        val spacing = DeepIDVTheme.spacing
        KitScreenScaffold(
            title = heading,
            background = palette.background,
            contentPadding = 0.dp,
            modifier = modifier,
            maxContentWidth = PickerMaxWidth,
            overlay = {
                if (onCancel != null) {
                    CloseButton(onCancel, Modifier.align(Alignment.TopStart).padding(spacing.md))
                }
            },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = spacing.lg,
                        end = spacing.lg,
                        top = if (onCancel == null) spacing.xl else TopWithClose,
                        bottom = spacing.xl,
                    ),
                verticalArrangement = Arrangement.spacedBy(spacing.lg),
            ) {
                // Heading and subtitle are read as one heading, as iOS combines them.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {}
                        .headingSemantics(),
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    BasicText(
                        heading,
                        style = DeepIDVTheme.typography.heading(HeadingSize).copy(
                            fontWeight = FontWeight.SemiBold,
                            color = palette.text,
                        ),
                    )
                    BasicText(
                        stringResource(R.string.deepidv_choose_the_document_you_have_with_you),
                        style = DeepIDVTheme.typography.body(SubtitleSize).copy(color = palette.secondaryText),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                    availableTypes.forEach { type ->
                        DocumentTypeRow(
                            type = type,
                            isSelected = type == selected,
                            palette = palette,
                            onClick = {
                                selected = type
                                onSelect(type)
                            },
                        )
                    }
                }

                SecureNote(Modifier.fillMaxWidth().padding(top = spacing.sm))
            }
        }
    }
}

/** One document: a small drawing of it, its name, a line about it and a chevron. */
@Composable
private fun DocumentTypeRow(
    type: DocumentType,
    isSelected: Boolean,
    palette: DeepIDVPalette,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(DeepIDVTheme.cardRadius)
    val spacing = DeepIDVTheme.spacing
    Row(
        Modifier
            .fillMaxWidth()
            .pressStyle(onClick)
            .semantics { selected = isSelected }
            .then(
                // A soft lift in light; dark cards sit flat, as on iOS.
                if (DeepIDVTheme.isDark) {
                    Modifier
                } else {
                    Modifier.dropShadow(
                        shape,
                        Shadow(radius = RowShadowRadius, color = Color.Black.copy(alpha = ROW_SHADOW_OPACITY), offset = DpOffset(0.dp, RowShadowY)),
                    )
                },
            )
            .background(palette.card, shape)
            .border(
                if (isSelected) SelectedBorder else RowBorder,
                if (isSelected) DeepIDVTheme.colors.primary else palette.cardLine,
                shape,
            )
            .padding(spacing.md),
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DocumentThumbnail(type, palette, Modifier.size(ThumbnailWidth, ThumbnailHeight))
        // Longer languages wrap rather than cut off.
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TitleDetailGap)) {
            BasicText(
                type.pickerTitle().resolve(),
                style = DeepIDVTheme.typography.body(TitleSize).copy(
                    fontWeight = FontWeight.SemiBold,
                    color = palette.text,
                ),
            )
            BasicText(
                type.pickerDetail().resolve(),
                style = DeepIDVTheme.typography.body(DetailSize).copy(color = palette.secondaryText),
            )
        }
        Image(
            DeepIDVIcons.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(ChevronSize),
            colorFilter = ColorFilter.tint(palette.secondaryText),
        )
    }
}

/** A passport booklet, or a plain card's front at 0.4 scale. Decoration only. iOS `DocumentThumbnail`. */
@Composable
private fun DocumentThumbnail(type: DocumentType, palette: DeepIDVPalette, modifier: Modifier = Modifier) {
    Box(modifier.a11yHidden(), contentAlignment = Alignment.Center) {
        if (type == DocumentType.PASSPORT) {
            Column(
                Modifier
                    .size(BookletWidth, BookletHeight)
                    .background(DeepIDVTheme.colors.primary, RoundedCornerShape(BookletRadius)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                val ink = Color.White.opacity(BOOKLET_INK_OPACITY)
                Canvas(Modifier.size(GlobeSize)) { drawGlobe(ink) }
                Box(Modifier.size(BookletLineWidth, BookletLineHeight).background(ink, CircleShape))
            }
        } else {
            Box(Modifier.size(MiniCardWidth, MiniCardHeight), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .requiredSize(FullCardWidth, FullCardHeight)
                        .graphicsLayer {
                            scaleX = MINI_CARD_SCALE
                            scaleY = MINI_CARD_SCALE
                        },
                ) {
                    CardFace(back = false, palette = palette)
                }
            }
        }
    }
}

/** A globe: an outline, the equator and a meridian. The stand-in for iOS's `globe` symbol. */
private fun DrawScope.drawGlobe(color: Color) {
    val stroke = Stroke(width = 1.5.dp.toPx())
    val r = size.minDimension / 2 - stroke.width / 2
    drawCircle(color, r, center, style = stroke)
    drawLine(color, Offset(center.x - r, center.y), Offset(center.x + r, center.y), stroke.width)
    drawOval(color, Offset(center.x - r * 0.45f, center.y - r), Size(r * 0.9f, r * 2), style = stroke)
}

private val PickerMaxWidth = 560.dp
/** Room above the heading for the close button. iOS 72 pt. */
private val TopWithClose = 72.dp
private val HeadingSize = 28.sp
private val SubtitleSize = 16.sp
private val TitleSize = 18.sp
private val DetailSize = 14.sp
private val TitleDetailGap = 3.dp
private val ChevronSize = 20.dp
private val RowBorder = 1.dp
private val SelectedBorder = 2.dp
private val RowShadowRadius = 12.dp
private val RowShadowY = 4.dp
private const val ROW_SHADOW_OPACITY = 0.06f
private val ThumbnailWidth = 76.dp
private val ThumbnailHeight = 56.dp
private val BookletWidth = 40.dp
private val BookletHeight = 54.dp
private val BookletRadius = 6.dp
private val GlobeSize = 18.dp
private val BookletLineWidth = 18.dp
private val BookletLineHeight = 2.5.dp
private const val BOOKLET_INK_OPACITY = 0.85f
private val FullCardWidth = 190.dp
private val FullCardHeight = 120.dp
private val MiniCardWidth = 76.dp
private val MiniCardHeight = 48.dp
private const val MINI_CARD_SCALE = 0.4f
