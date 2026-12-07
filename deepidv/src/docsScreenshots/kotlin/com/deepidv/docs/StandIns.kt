package com.deepidv.docs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/*
 * What the camera "sees" in the screenshots, drawn rather than photographed:
 * a blurred warm room, a sample card or passport page with an obviously fake
 * holder, and a flat head-and-shoulders silhouette. No real person, no real ID.
 */

/** The document held up to the camera. */
internal enum class SampleDocument { CARD, PASSPORT }

private val Skin = Color(0xFFDAB89F)

/** The out-of-focus room behind the document: warm, lighter where the card is held. */
@Composable
internal fun RoomScene(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) { drawRoom() }
}

internal fun DrawScope.drawRoom() {
    drawRect(Color(0xFF34302B))
    drawRect(
        Brush.radialGradient(
            0f to Color(0xFF8F7660),
            0.35f to Color(0xFF6E5E50),
            0.75f to Color(0xFF443C35),
            1f to Color(0xFF34302B),
            center = Offset(size.width * 0.36f, size.height * 0.44f),
            radius = size.width * 1.05f,
        ),
    )
    // Darker towards the floor.
    drawRect(
        Brush.verticalGradient(
            0f to Color.Transparent,
            0.55f to Color.Transparent,
            1f to Color(0x66101010),
        ),
    )
}

/** The dim room behind a face: one soft light from above. */
internal fun DrawScope.drawFaceRoom() {
    drawRect(Color(0xFF3F3832))
    drawRect(
        Brush.radialGradient(
            listOf(Color(0xFF51483F), Color(0xFF3F3832)),
            center = Offset(size.width * 0.5f, size.height * 0.33f),
            radius = size.width * 0.9f,
        ),
    )
}

/**
 * A head-and-shoulders silhouette framed for [oval]: a flat skin-tone head and
 * shoulders. Seen only through the oval, as the iOS stand-in is, unless
 * [clipToOval] is off (a thumbnail clips it itself).
 */
internal fun DrawScope.drawPerson(oval: Rect, clipToOval: Boolean = true) {
    val clip = Path().apply { if (clipToOval) addOval(oval) else addRect(Rect(Offset.Zero, size)) }
    clipPath(clip) {
        val w = oval.width
        val h = oval.height
        val headCenter = Offset(oval.center.x, oval.top + h * 0.445f)
        drawOval(
            Skin,
            Offset(headCenter.x - w * 0.205f, headCenter.y - h * 0.163f),
            Size(w * 0.41f, h * 0.326f),
        )
        val shoulders = Rect(
            oval.center.x - w * 0.43f,
            oval.top + h * 0.675f,
            oval.center.x + w * 0.43f,
            oval.top + h * 1.25f,
        )
        drawOval(Skin, shoulders.topLeft, shoulders.size)
    }
}

/** The face camera's view: the room, and the person framed for [oval]. */
internal fun DrawScope.drawFaceScene(oval: Rect) {
    drawFaceRoom()
    drawPerson(oval)
}

/**
 * A sample ID in [rect]: "SAMPLE DRIVER LICENSE" (or a passport data page),
 * a grey portrait silhouette and monospace fields for "SAMPLE, ALEX".
 * [upsideDown] turns it half a turn, as a card held the wrong way up.
 */
internal fun DrawScope.drawSampleDocument(
    rect: Rect,
    kind: SampleDocument,
    measurer: TextMeasurer,
    upsideDown: Boolean = false,
) {
    rotate(if (upsideDown) 180f else 0f, pivot = rect.center) {
        drawDocumentUpright(rect, kind, measurer)
    }
}

private fun DrawScope.drawDocumentUpright(rect: Rect, kind: SampleDocument, measurer: TextMeasurer) {
    val w = rect.width
    val h = rect.height
    val radius = CornerRadius(minOf(w, h) * 0.075f)
    val shape = Path().apply { addRoundRect(RoundRect(rect, radius)) }
    clipPath(shape) {
        // The laminate: cool blue at the top left, warm cream at the bottom right.
        drawRect(
            Brush.linearGradient(
                listOf(Color(0xFFD9E5EE), Color(0xFFE9EDEC), Color(0xFFF3EEDB)),
                start = rect.topLeft,
                end = rect.bottomRight,
            ),
            rect.topLeft,
            rect.size,
        )
        drawRect(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.55f), Color.Transparent),
                center = Offset(rect.left + w * 0.72f, rect.top + h * 0.3f),
                radius = w * 0.45f,
            ),
            rect.topLeft,
            rect.size,
        )
        if (kind == SampleDocument.PASSPORT) drawGuilloche(rect)

        val pad = w * 0.06f
        val title = if (kind == SampleDocument.CARD) "SAMPLE DRIVER LICENSE" else "PASSPORT · SAMPLE"
        val titleSize = h * (if (kind == SampleDocument.CARD) 0.078f else 0.072f)
        drawText(
            measurer,
            title,
            topLeft = Offset(rect.left + pad, rect.top + h * (if (kind == SampleDocument.CARD) 0.1f else 0.07f)),
            style = TextStyle(
                color = Color(0xFF1D4C8A),
                fontSize = titleSize.toSp(this),
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.SansSerif,
                letterSpacing = 0.01.sp,
            ),
        )

        // The portrait box with a grey person in it.
        val photoTop = rect.top + h * (if (kind == SampleDocument.CARD) 0.27f else 0.235f)
        val photo = Rect(rect.left + pad, photoTop, rect.left + pad + w * 0.245f, photoTop + h * 0.52f)
        drawRoundRect(
            Color.Black.copy(alpha = 0.10f),
            photo.topLeft + Offset(0f, h * 0.012f),
            photo.size,
            CornerRadius(w * 0.012f),
        )
        drawRoundRect(Color(0xFFB6C1CD), photo.topLeft, photo.size, CornerRadius(w * 0.012f))
        val pw = photo.width
        val ph = photo.height
        drawCircle(Color.White, pw * 0.2f, Offset(photo.center.x, photo.top + ph * 0.36f))
        val body = Path().apply {
            val top = photo.top + ph * 0.58f
            val bottom = photo.top + ph * 0.8f
            moveTo(photo.left + pw * 0.2f, bottom)
            cubicTo(
                photo.left + pw * 0.2f, top - ph * 0.02f,
                photo.right - pw * 0.2f, top - ph * 0.02f,
                photo.right - pw * 0.2f, bottom,
            )
            close()
        }
        drawPath(body, Color.White)

        // The fields, in a monospace column.
        val fieldSize = h * (if (kind == SampleDocument.CARD) 0.063f else 0.056f)
        val fieldStyle = TextStyle(
            color = Color(0xFF2B2E34),
            fontSize = fieldSize.toSp(this),
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
        )
        val fieldsLeft = photo.right + w * 0.055f
        val lines = listOf("NAME  SAMPLE, ALEX", "DOB   01-01-1990", "EXP   01-01-2030", "NO.   X0000-00000-00000")
        val gap = h * (if (kind == SampleDocument.CARD) 0.107f else 0.094f)
        lines.forEachIndexed { i, line ->
            drawText(measurer, line, Offset(fieldsLeft, photo.top + h * 0.005f + gap * i), fieldStyle)
        }

        if (kind == SampleDocument.PASSPORT) {
            // The machine-readable zone, filled with placeholders.
            val mrzStyle = fieldStyle.copy(fontSize = (h * 0.044f).toSp(this), color = Color(0xFF3A3D44))
            val mrz = listOf(
                "P<SMPSAMPLE<<ALEX<<<<<<<<<<<<<<<<<<<<<<<<<<",
                "X000000000SMP9001011<3001014<<<<<<<<<<<<<<00",
            )
            mrz.forEachIndexed { i, line ->
                drawText(
                    measurer,
                    line,
                    Offset(rect.left + pad, rect.top + h * (0.8f + 0.075f * i)),
                    mrzStyle,
                    softWrap = false,
                    size = Size(w - pad * 2, h * 0.08f),
                )
            }
        }
    }
}

/** Fine wavy lines across a passport page. */
private fun DrawScope.drawGuilloche(rect: Rect) {
    val ink = Color(0xFF7E9CB8).copy(alpha = 0.14f)
    for (row in 0 until 9) {
        val path = Path()
        val baseY = rect.top + rect.height * (0.1f + row * 0.1f)
        val steps = 60
        for (i in 0..steps) {
            val x = rect.left + rect.width * i / steps
            val y = baseY + rect.height * 0.02f * kotlin.math.sin((i / 4.0 + row).toFloat())
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, ink, style = androidx.compose.ui.graphics.drawscope.Stroke(rect.height * 0.004f))
    }
}

private fun Float.toSp(density: Density): TextUnit = with(density) { this@toSp.toSp() }

/** Draws [block] into a new [width] x [height] bitmap, for the frozen photos the screens show. */
internal fun renderBitmap(width: Int, height: Int, density: Density, block: DrawScope.() -> Unit): ImageBitmap {
    val bitmap = ImageBitmap(width, height)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(width.toFloat(), height.toFloat()), block)
    return bitmap
}

/** A photo of the sample document, as the camera crops it to the window. */
internal fun documentPhoto(
    width: Int,
    height: Int,
    kind: SampleDocument,
    measurer: TextMeasurer,
    density: Density,
): ImageBitmap = renderBitmap(width, height, density) {
    drawRoom()
    drawSampleDocument(Rect(0f, 0f, size.width, size.height).deflate(size.height * 0.012f), kind, measurer)
}

/** A selfie cropped to [oval]'s size: the person framed as in the oval. */
internal fun selfiePhoto(width: Int, height: Int, density: Density): ImageBitmap =
    renderBitmap(width, height, density) { drawFaceScene(Rect(0f, 0f, size.width, size.height)) }

/** A square selfie thumbnail: the head and shoulders centred. */
internal fun selfieThumbnail(side: Int, density: Density): ImageBitmap = renderBitmap(side, side, density) {
    drawFaceRoom()
    val s = size.width
    drawPerson(Rect(s * 0.12f, s * 0.08f, s * 0.88f, s * 1.1f), clipToOval = false)
}
