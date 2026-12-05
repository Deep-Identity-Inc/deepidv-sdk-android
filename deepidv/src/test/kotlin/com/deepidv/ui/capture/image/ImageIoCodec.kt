package com.deepidv.ui.capture.image

import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.LumaPlane
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageReadParam
import javax.imageio.ImageWriteParam
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * [ImageCodec] over `javax.imageio`, so the crop, rotation and scaling the
 * Android codec does on bitmaps can be checked on a plain JVM with real JPEGs.
 */
internal class ImageIoCodec : ImageCodec {

    override fun jpegSize(jpeg: ByteArray): Pair<Int, Int>? = ImageIO.createImageInputStream(jpeg.inputStream()).use { input ->
        val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
        try {
            reader.input = input
            reader.getWidth(0) to reader.getHeight(0)
        } finally {
            reader.dispose()
        }
    }

    override fun transcode(jpeg: ByteArray, storedCrop: PixelRect?, rotation: Int, maxDimension: Int, quality: Int): ByteArray? {
        val image = decode(jpeg, storedCrop) ?: return null
        return encodeJpeg(scaled(rotated(image, rotation), maxDimension), quality)
    }

    override fun encodeColor(frame: ColorFrame, storedCrop: PixelRect?, extraRotation: Int, maxDimension: Int, quality: Int): ByteArray? {
        val whole = nv21ToImage(frame)
        val cropped = if (storedCrop == null) whole else cropOf(whole, storedCrop) ?: return null
        return encodeJpeg(scaled(rotated(cropped, frame.rotationDegrees + extraRotation), maxDimension), quality)
    }

    override fun lumaOf(jpeg: ByteArray, rotation: Int, targetWidth: Int): LumaPlane? {
        if (targetWidth <= 0) return null
        val upright = rotated(decode(jpeg, null) ?: return null, rotation)
        val height = max(1, (upright.height.toDouble() * targetWidth / upright.width).roundToInt())
        val image = resized(upright, targetWidth, height)
        val bytes = ByteArray(targetWidth * height)
        for (y in 0 until height) {
            for (x in 0 until targetWidth) {
                val p = image.getRGB(x, y)
                val luma = 0.299 * ((p shr 16) and 0xFF) + 0.587 * ((p shr 8) and 0xFF) + 0.114 * (p and 0xFF)
                bytes[y * targetWidth + x] = luma.roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return LumaPlane(targetWidth, height, targetWidth, bytes)
    }

    /** Decodes only [region] of [jpeg] (the whole image when null); null when unreadable or the region is empty. */
    private fun decode(jpeg: ByteArray, region: PixelRect?): BufferedImage? =
        ImageIO.createImageInputStream(jpeg.inputStream()).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.input = input
                val param: ImageReadParam = reader.defaultReadParam
                if (region != null) {
                    val left = max(0, region.left)
                    val top = max(0, region.top)
                    val right = min(reader.getWidth(0), region.right)
                    val bottom = min(reader.getHeight(0), region.bottom)
                    if (right <= left || bottom <= top) return null
                    param.sourceRegion = java.awt.Rectangle(left, top, right - left, bottom - top)
                }
                toRgb(reader.read(0, param))
            } finally {
                reader.dispose()
            }
        }

    private fun cropOf(image: BufferedImage, rect: PixelRect): BufferedImage? {
        val left = max(0, rect.left)
        val top = max(0, rect.top)
        val right = min(image.width, rect.right)
        val bottom = min(image.height, rect.bottom)
        if (right <= left || bottom <= top) return null
        return toRgb(image.getSubimage(left, top, right - left, bottom - top))
    }

    private fun scaled(image: BufferedImage, maxDimension: Int): BufferedImage {
        val (width, height) = ImageProcessor.scaledSize(image.width, image.height, maxDimension)
        return if (width == image.width && height == image.height) image else resized(image, width, height)
    }

    private fun resized(image: BufferedImage, width: Int, height: Int): BufferedImage {
        if (width == image.width && height == image.height) return image
        val out = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(image, 0, 0, width, height, null)
        g.dispose()
        return out
    }

    private fun encodeJpeg(image: BufferedImage, quality: Int): ByteArray? {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").asSequence().firstOrNull() ?: return null
        val stream = ByteArrayOutputStream()
        return try {
            ImageIO.createImageOutputStream(stream).use { output ->
                writer.output = output
                val param = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = quality / 100f
                }
                writer.write(null, IIOImage(image, null, null), param)
            }
            stream.toByteArray()
        } finally {
            writer.dispose()
        }
    }
}

/** [image] turned clockwise by [degrees] (a multiple of 90). */
internal fun rotated(image: BufferedImage, degrees: Int): BufferedImage {
    val turn = ((degrees % 360) + 360) % 360
    if (turn == 0) return image
    val sideways = turn == 90 || turn == 270
    val width = if (sideways) image.height else image.width
    val height = if (sideways) image.width else image.height
    val transform = when (turn) {
        90 -> AffineTransform(0.0, 1.0, -1.0, 0.0, image.height.toDouble(), 0.0)
        180 -> AffineTransform(-1.0, 0.0, 0.0, -1.0, image.width.toDouble(), image.height.toDouble())
        270 -> AffineTransform(0.0, -1.0, 1.0, 0.0, 0.0, image.width.toDouble())
        else -> error("rotation must be a multiple of 90, was $degrees")
    }
    val out = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    val g = out.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR)
    g.drawImage(image, transform, null)
    g.dispose()
    return out
}

private fun toRgb(image: BufferedImage): BufferedImage {
    if (image.type == BufferedImage.TYPE_INT_RGB && image.minX == 0 && image.minY == 0) return image
    val out = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
    val g = out.createGraphics()
    g.drawImage(image, 0, 0, null)
    g.dispose()
    return out
}

/** NV21 to RGB, the BT.601 limited-range inverse of [Nv21.fromArgb]. */
private fun nv21ToImage(frame: ColorFrame): BufferedImage {
    val width = frame.width
    val out = BufferedImage(width, frame.height, BufferedImage.TYPE_INT_RGB)
    val chroma = width * frame.height
    for (y in 0 until frame.height) {
        for (x in 0 until width) {
            val c = (frame.nv21[y * width + x].toInt() and 0xFF) - 16
            val pair = chroma + (y / 2) * width + (x / 2) * 2
            val e = (frame.nv21[pair].toInt() and 0xFF) - 128
            val d = (frame.nv21[pair + 1].toInt() and 0xFF) - 128
            val r = ((298 * c + 409 * e + 128) shr 8).coerceIn(0, 255)
            val g = ((298 * c - 100 * d - 208 * e + 128) shr 8).coerceIn(0, 255)
            val b = ((298 * c + 516 * d + 128) shr 8).coerceIn(0, 255)
            out.setRGB(x, y, (r shl 16) or (g shl 8) or b)
        }
    }
    return out
}

/** A colour frame that shows [upright] once turned by [rotationDegrees]: stored turned by −[rotationDegrees]. */
internal fun colorFrameOf(upright: BufferedImage, rotationDegrees: Int): ColorFrame {
    val stored = rotated(upright, -rotationDegrees)
    val pixels = stored.getRGB(0, 0, stored.width, stored.height, null, 0, stored.width)
    return ColorFrame(stored.width, stored.height, rotationDegrees, Nv21.fromArgb(pixels, stored.width, stored.height), 0L)
}

/** An upright [width]×[height] scene: a grey room, a solid red [card] and a solid blue "face". */
internal fun syntheticScene(width: Int, height: Int, card: PixelRect, face: PixelRect? = null): BufferedImage {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    g.color = Color(128, 128, 128)
    g.fillRect(0, 0, width, height)
    g.color = Color(220, 30, 30)
    g.fillRect(card.left, card.top, card.width, card.height)
    if (face != null) {
        g.color = Color(20, 30, 230)
        g.fillRect(face.left, face.top, face.width, face.height)
    }
    g.dispose()
    return image
}

/**
 * [syntheticScene] as a camera JPEG stored turned by −[rotation], so turning
 * it clockwise by [rotation] (the frame's `jpegRotation`) restores the scene.
 */
internal fun syntheticPhoto(width: Int, height: Int, card: PixelRect, face: PixelRect? = null, rotation: Int = 0): ByteArray {
    val stored = rotated(syntheticScene(width, height, card, face), -rotation)
    val stream = ByteArrayOutputStream()
    check(ImageIO.write(stored, "jpeg", stream))
    return stream.toByteArray()
}

/** Whether any pixel is the synthetic "face" blue. */
internal fun BufferedImage.containsBlue(): Boolean {
    for (y in 0 until height) {
        for (x in 0 until width) {
            val p = getRGB(x, y)
            if ((p and 0xFF) > 180 && ((p shr 16) and 0xFF) < 80 && ((p shr 8) and 0xFF) < 80) return true
        }
    }
    return false
}
