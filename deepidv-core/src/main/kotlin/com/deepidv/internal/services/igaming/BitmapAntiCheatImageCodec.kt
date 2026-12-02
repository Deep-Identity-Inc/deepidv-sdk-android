package com.deepidv.internal.services.igaming

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The production [AntiCheatImageCodec], on `android.graphics`.
 *
 * The only `android.graphics` code in the anti-cheat path, kept this thin so the
 * ladder in [AntiCheatImageNormalizer] stays JVM-testable. This file does not
 * run under JVM unit tests; it is verified on device (Phase 7).
 */
internal object BitmapAntiCheatImageCodec : AntiCheatImageCodec {

    override fun longestSide(bytes: ByteArray): Int? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        return max(options.outWidth, options.outHeight)
    }

    override fun encodeThumbnail(bytes: ByteArray, maxDimension: Int, quality: Int): ByteArray? {
        // Every bitmap made along the way, recycled once in `finally`.
        // createScaledBitmap and createBitmap may hand back their input, hence distinct().
        val bitmaps = mutableListOf<Bitmap>()
        return try {
            val longest = longestSide(bytes) ?: return null
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(longest, maxDimension)
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?.also(bitmaps::add)
                ?: return null

            val decodedLongest = max(decoded.width, decoded.height)
            val scaled = if (decodedLongest > maxDimension) {
                val factor = maxDimension.toDouble() / decodedLongest
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * factor).roundToInt().coerceAtLeast(1),
                    (decoded.height * factor).roundToInt().coerceAtLeast(1),
                    true,
                ).also(bitmaps::add)
            } else {
                decoded
            }

            val oriented = orientationMatrix(bytes)?.let { matrix ->
                Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, matrix, true)
                    .also(bitmaps::add)
            } ?: scaled

            val out = ByteArrayOutputStream()
            if (!oriented.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
            out.toByteArray()
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            // A smaller rung may still fit in memory.
            null
        } finally {
            bitmaps.distinct().forEach { it.recycle() }
        }
    }

    /** The largest power-of-two sample size that keeps the longest side at or above [maxDimension]. */
    private fun sampleSizeFor(longest: Int, maxDimension: Int): Int {
        var sample = 1
        while (longest / (sample * 2) >= maxDimension) sample *= 2
        return sample
    }

    /** The transform that makes the image upright, or `null` when it already is or has no EXIF. */
    private fun orientationMatrix(bytes: ByteArray): Matrix? {
        val orientation = try {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } catch (e: IOException) {
            return null
        }
        return when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Matrix().apply { setScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_180 -> Matrix().apply { setRotate(180f) }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> Matrix().apply {
                setRotate(180f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> Matrix().apply {
                setRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> Matrix().apply { setRotate(90f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> Matrix().apply {
                setRotate(-90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> Matrix().apply { setRotate(-90f) }
            else -> null
        }
    }
}
