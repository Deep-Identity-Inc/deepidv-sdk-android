package com.deepidv.ui.capture.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Build
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.LumaPlane
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * [ImageCodec] over Android bitmaps. Only the requested region is decoded, at
 * the largest power-of-two subsample that keeps it at or above the target
 * size, and one matrix pass then turns it and scales it exactly, so a 12 MP
 * still never exists at full size just to be shrunk.
 *
 * Never throws (an unreadable image, a failed encode or running out of memory
 * all give null) and recycles every bitmap it makes on every path. Device-only:
 * the JVM tests check the same contract through `ImageIoCodec`.
 */
internal class AndroidImageCodec : ImageCodec {

    override fun jpegSize(jpeg: ByteArray): Pair<Int, Int>? = guarded {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else bounds.outWidth to bounds.outHeight
    }

    override fun transcode(jpeg: ByteArray, storedCrop: PixelRect?, rotation: Int, maxDimension: Int, quality: Int): ByteArray? =
        guarded {
            val decoder = regionDecoder(jpeg) ?: return@guarded null
            try {
                val region = clipped(storedCrop, decoder.width, decoder.height) ?: return@guarded null
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sampleSizeFor(region.width, region.height, maxDimension)
                }
                val decoded = decoder.decodeRegion(region.toRect(), options) ?: return@guarded null
                encodeUpright(decoded, region.width, region.height, rotation, maxDimension, quality)
            } finally {
                decoder.recycle()
            }
        }

    override fun encodeColor(frame: ColorFrame, storedCrop: PixelRect?, extraRotation: Int, maxDimension: Int, quality: Int): ByteArray? =
        guarded {
            val crop = evenCrop(storedCrop, frame.width, frame.height) ?: return@guarded null
            val stream = ByteArrayOutputStream()
            val compressed = YuvImage(frame.nv21, ImageFormat.NV21, frame.width, frame.height, null)
                .compressToJpeg(crop.toRect(), COLOUR_INTERMEDIATE_QUALITY, stream)
            if (!compressed) return@guarded null
            val jpeg = stream.toByteArray()
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(crop.width, crop.height, maxDimension)
            }
            val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: return@guarded null
            encodeUpright(decoded, crop.width, crop.height, frame.rotationDegrees + extraRotation, maxDimension, quality)
        }

    override fun lumaOf(jpeg: ByteArray, rotation: Int, targetWidth: Int): LumaPlane? = guarded {
        if (targetWidth <= 0) return@guarded null
        val (storedWidth, storedHeight) = jpegSize(jpeg) ?: return@guarded null
        val sideways = isSideways(rotation)
        val uprightWidth = if (sideways) storedHeight else storedWidth
        val uprightHeight = if (sideways) storedWidth else storedHeight
        val targetHeight = max(1, (uprightHeight.toDouble() * targetWidth / uprightWidth).roundToInt())
        // Subsampled toward the target width (not the long edge), so a portrait
        // frame is never decoded narrower than asked for.
        var sample = 1
        while (uprightWidth / (sample * 2) >= targetWidth) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: return@guarded null
        val upright = transformed(decoded, rotation, targetWidth, targetHeight)
        try {
            val pixels = IntArray(targetWidth * targetHeight)
            upright.getPixels(pixels, 0, targetWidth, 0, 0, targetWidth, targetHeight)
            val bytes = ByteArray(pixels.size)
            for (i in pixels.indices) {
                val p = pixels[i]
                val luma = 0.299 * ((p shr 16) and 0xFF) + 0.587 * ((p shr 8) and 0xFF) + 0.114 * (p and 0xFF)
                bytes[i] = luma.roundToInt().coerceIn(0, 255).toByte()
            }
            LumaPlane(targetWidth, targetHeight, targetWidth, bytes)
        } finally {
            upright.recycle()
        }
    }

    /**
     * Turns [decoded] (a subsample of a [sourceWidth]×[sourceHeight] image)
     * clockwise by [rotation], scales it so the full-size long edge fits
     * [maxDimension], and encodes it. Recycles every bitmap.
     */
    private fun encodeUpright(
        decoded: Bitmap,
        sourceWidth: Int,
        sourceHeight: Int,
        rotation: Int,
        maxDimension: Int,
        quality: Int,
    ): ByteArray? {
        val (width, height) = ImageProcessor.scaledSize(sourceWidth, sourceHeight, maxDimension)
        if (width <= 0 || height <= 0) {
            decoded.recycle()
            return null
        }
        val sideways = isSideways(rotation)
        val upright = transformed(decoded, rotation, if (sideways) height else width, if (sideways) width else height)
        try {
            val stream = ByteArrayOutputStream()
            return if (upright.compress(Bitmap.CompressFormat.JPEG, quality, stream)) stream.toByteArray() else null
        } finally {
            upright.recycle()
        }
    }

    /**
     * [bitmap] turned clockwise by [rotation] and scaled to exactly
     * [uprightWidth]×[uprightHeight], in one matrix pass. [bitmap] is recycled
     * unless it is itself the result, including when the pass fails.
     */
    private fun transformed(bitmap: Bitmap, rotation: Int, uprightWidth: Int, uprightHeight: Int): Bitmap {
        val turn = ((rotation % 360) + 360) % 360
        val sideways = turn == 90 || turn == 270
        val scaledWidth = if (sideways) uprightHeight else uprightWidth
        val scaledHeight = if (sideways) uprightWidth else uprightHeight
        if (turn == 0 && scaledWidth == bitmap.width && scaledHeight == bitmap.height) return bitmap
        val matrix = Matrix().apply {
            postScale(scaledWidth.toFloat() / bitmap.width, scaledHeight.toFloat() / bitmap.height)
            if (turn != 0) postRotate(turn.toFloat())
        }
        var result: Bitmap? = null
        try {
            result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            return result
        } finally {
            if (result !== bitmap) bitmap.recycle()
        }
    }

    private fun regionDecoder(jpeg: ByteArray): BitmapRegionDecoder? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
        }

    /** Runs [block], turning anything it throws (bad bytes, a failed allocation) into null. */
    private inline fun <T> guarded(block: () -> T?): T? = try {
        block()
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private companion object {
        // The NV21 crop is compressed once at this quality before the real
        // encode; high enough that the second encode is what sets the quality.
        const val COLOUR_INTERMEDIATE_QUALITY = 95
    }
}

/**
 * The largest power-of-two subsample that keeps a [width]×[height] image's long
 * edge at or above [target], so the exact scale afterwards only ever shrinks.
 * 1 for degenerate input.
 */
internal fun sampleSizeFor(width: Int, height: Int, target: Int): Int {
    if (width <= 0 || height <= 0 || target <= 0) return 1
    val longest = max(width, height)
    var sample = 1
    while (longest / (sample * 2) >= target) sample *= 2
    return sample
}

/**
 * [crop] (the whole frame when null) clipped to a [width]×[height] NV21 frame
 * with every edge on an even pixel, outward, since a chroma pair covers 2×2
 * pixels; null when nothing is left.
 */
internal fun evenCrop(crop: PixelRect?, width: Int, height: Int): PixelRect? {
    val whole = PixelRect(0, 0, width, height)
    val clipped = clipped(crop ?: whole, width, height) ?: return null
    val even = PixelRect(
        left = clipped.left and 1.inv(),
        top = clipped.top and 1.inv(),
        right = min(width and 1.inv(), (clipped.right + 1) and 1.inv()),
        bottom = min(height and 1.inv(), (clipped.bottom + 1) and 1.inv()),
    )
    return even.takeUnless { it.isEmpty }
}

private fun clipped(crop: PixelRect?, width: Int, height: Int): PixelRect? {
    if (crop == null) return PixelRect(0, 0, width, height).takeUnless { it.isEmpty }
    return PixelRect(
        left = max(0, crop.left),
        top = max(0, crop.top),
        right = min(width, crop.right),
        bottom = min(height, crop.bottom),
    ).takeUnless { it.isEmpty }
}

private fun isSideways(rotation: Int): Boolean = ((rotation % 360) + 360) % 360 % 180 == 90

private fun PixelRect.toRect(): Rect = Rect(left, top, right, bottom)
