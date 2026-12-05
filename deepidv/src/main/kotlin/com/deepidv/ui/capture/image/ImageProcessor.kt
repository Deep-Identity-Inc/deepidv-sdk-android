package com.deepidv.ui.capture.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import com.deepidv.DeepIDVException
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.LumaPlane
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns whatever the camera produced into an upright, bounded JPEG.
 *
 * Every image the SDK uploads goes through here, the shutter's full-resolution
 * still included. A phone sensor can hand back a 12 MP frame with its rotation
 * left in the metadata; uploading that as-is would mean multi-megabyte requests
 * whose orientation depends on how the device was held.
 */
internal object ImageProcessor {

    /** Longest edge of an uploaded image, in pixels. */
    const val MAX_DIMENSION: Int = 2000

    /** JPEG quality used for every re-encode, as a 0–100 percentage. */
    const val QUALITY: Int = 80

    /**
     * The size an image is resized to so its longest edge fits [maxDimension].
     *
     * Never upscales: a small image is already cheap to upload, and stretching it
     * would cost bytes without adding a pixel of detail. Degenerate input yields
     * `(0, 0)` rather than an exception, so a caller can branch on the result.
     */
    fun scaledSize(width: Int, height: Int, maxDimension: Int = MAX_DIMENSION): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || maxDimension <= 0) return 0 to 0
        val longest = max(width, height)
        if (longest <= maxDimension) return width to height
        val scale = maxDimension.toDouble() / longest
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    /**
     * Decodes [jpeg], applies [rotationDegrees], bounds it and re-encodes.
     *
     * The decode is done at a subsample first so a large frame never has to exist
     * at full size in memory just to be shrunk — the matrix step then takes it
     * the rest of the way to the exact target.
     */
    fun normalise(
        jpeg: ByteArray,
        rotationDegrees: Int,
        maxDimension: Int = MAX_DIMENSION,
        quality: Int = QUALITY,
    ): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw DeepIDVException.captureFailed("Unable to encode the captured image.")
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
        }
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
            ?: throw DeepIDVException.captureFailed("Unable to encode the captured image.")

        return try {
            compress(transform(decoded, rotationDegrees, maxDimension), quality)
        } catch (e: IllegalArgumentException) {
            throw DeepIDVException.captureFailed("Unable to encode the captured image.", e)
        } catch (e: OutOfMemoryError) {
            throw DeepIDVException.captureFailed("Unable to encode the captured image.", e)
        }
    }

    /**
     * Encodes a greyscale plane as a JPEG.
     *
     * The fallback path: when the shutter fails, the analysis frame the model was
     * already holding is all there is, and a grey image the OCR can read beats no
     * image at all.
     */
    fun encodeGreyscale(
        plane: LumaPlane,
        maxDimension: Int = MAX_DIMENSION,
        quality: Int = QUALITY,
    ): ByteArray {
        if (plane.width <= 0 || plane.height <= 0) {
            throw DeepIDVException.captureFailed("Unable to encode the captured image.")
        }
        val pixels = IntArray(plane.width * plane.height)
        for (y in 0 until plane.height) {
            val row = y * plane.width
            for (x in 0 until plane.width) {
                val luma = plane.at(x, y)
                pixels[row + x] = 0xFF shl 24 or (luma shl 16) or (luma shl 8) or luma
            }
        }
        return try {
            val bitmap = Bitmap.createBitmap(pixels, plane.width, plane.height, Bitmap.Config.ARGB_8888)
            compress(transform(bitmap, rotationDegrees = 0, maxDimension = maxDimension), quality)
        } catch (e: IllegalArgumentException) {
            throw DeepIDVException.captureFailed("Unable to encode the captured image.", e)
        } catch (e: OutOfMemoryError) {
            throw DeepIDVException.captureFailed("Unable to encode the captured image.", e)
        }
    }

    /**
     * Encodes a colour NV21 frame as an upright, bounded JPEG.
     *
     * The frame is compressed at full size first, then [normalise] applies the
     * frame's rotation and the bounds.
     */
    fun encodeNv21(
        frame: ColorFrame,
        maxDimension: Int = MAX_DIMENSION,
        quality: Int = QUALITY,
    ): ByteArray {
        val jpeg = try {
            val stream = ByteArrayOutputStream()
            val ok = YuvImage(frame.nv21, ImageFormat.NV21, frame.width, frame.height, null)
                .compressToJpeg(Rect(0, 0, frame.width, frame.height), 95, stream)
            if (!ok) throw DeepIDVException.captureFailed("Unable to encode the captured image.")
            stream.toByteArray()
        } catch (e: IllegalArgumentException) {
            throw DeepIDVException.captureFailed("Unable to encode the captured image.", e)
        }
        return normalise(jpeg, frame.rotationDegrees, maxDimension, quality)
    }

    /**
     * The largest power-of-two subsample that still leaves the image at or above
     * [maxDimension], so the matrix step scales down rather than up.
     */
    private fun sampleSize(width: Int, height: Int, maxDimension: Int): Int {
        var sample = 1
        while (max(width, height) / (sample * 2) >= maxDimension) {
            sample *= 2
        }
        return sample
    }

    /** Rotates and resizes in one matrix pass, skipping the copy when neither applies. */
    private fun transform(bitmap: Bitmap, rotationDegrees: Int, maxDimension: Int): Bitmap {
        val (targetWidth, targetHeight) = scaledSize(bitmap.width, bitmap.height, maxDimension)
        val rotation = ((rotationDegrees % 360) + 360) % 360
        if (rotation == 0 && targetWidth == bitmap.width && targetHeight == bitmap.height) {
            return bitmap
        }
        val matrix = Matrix().apply {
            postScale(targetWidth.toFloat() / bitmap.width, targetHeight.toFloat() / bitmap.height)
            if (rotation != 0) postRotate(rotation.toFloat())
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) bitmap.recycle()
        return transformed
    }

    private fun compress(bitmap: Bitmap, quality: Int): ByteArray {
        val stream = ByteArrayOutputStream()
        val compressed = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        bitmap.recycle()
        if (!compressed) {
            throw DeepIDVException.captureFailed("Unable to encode the captured image.")
        }
        return stream.toByteArray()
    }
}
