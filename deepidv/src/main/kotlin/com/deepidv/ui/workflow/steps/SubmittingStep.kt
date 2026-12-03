package com.deepidv.ui.workflow.steps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.deepidv.FileInput
import com.deepidv.ui.components.kit.SubmittingScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The longest edge, in pixels, a submitting-screen thumbnail is decoded to at least. */
private const val THUMBNAIL_MAX_EDGE = 600

/**
 * The `inSampleSize` that decodes a [width] × [height] image no smaller than
 * [maxEdge] on its longer side: the largest power of two that keeps it there,
 * and at least 1.
 */
internal fun thumbnailSampleSize(width: Int, height: Int, maxEdge: Int = THUMBNAIL_MAX_EDGE): Int {
    val longest = maxOf(width, height)
    var sampleSize = 1
    while (longest / (sampleSize * 2) >= maxEdge) sampleSize *= 2
    return sampleSize
}

/**
 * The ID step while its photos are sent: the submitting screen with the
 * document and the selfie just taken.
 *
 * Each photo is decoded and downsampled on [Dispatchers.IO], so the main thread
 * never decodes and no full-resolution bitmap is held. Until a thumbnail is ready,
 * or when one cannot be decoded, the screen shows its working badge instead.
 */
@Composable
internal fun SubmittingStep(photos: SubmittedPhotos, modifier: Modifier = Modifier) {
    val document by rememberThumbnail(photos.document)
    val selfie by rememberThumbnail(photos.selfie)
    SubmittingScreen(document = document, selfie = selfie, modifier = modifier)
}

@Composable
private fun rememberThumbnail(input: FileInput?): State<ImageBitmap?> =
    produceState<ImageBitmap?>(initialValue = null, input) {
        value = input?.let { withContext(Dispatchers.IO) { decodeThumbnail(it) } }
    }

/**
 * [input] decoded at thumbnail size, or `null` when it cannot be decoded: any
 * failure costs only the thumbnail. Base64 is decoded to bytes once, not per pass.
 */
private fun decodeThumbnail(input: FileInput): ImageBitmap? = try {
    val source = if (input is FileInput.Base64) FileInput.Bytes(base64Bytes(input.encoded)) else input
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    decode(source, bounds)
    val options = BitmapFactory.Options().apply {
        inSampleSize = thumbnailSampleSize(bounds.outWidth, bounds.outHeight)
    }
    decode(source, options)?.asImageBitmap()
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
}

private fun decode(input: FileInput, options: BitmapFactory.Options): Bitmap? = when (input) {
    is FileInput.Bytes -> BitmapFactory.decodeByteArray(input.bytes, 0, input.bytes.size, options)
    is FileInput.File -> BitmapFactory.decodeFile(input.file.path, options)
    is FileInput.ContentUri -> input.contentResolver.openInputStream(input.uri)?.use {
        BitmapFactory.decodeStream(it, null, options)
    }
    is FileInput.Base64 -> decode(FileInput.Bytes(base64Bytes(input.encoded)), options)
}

/** The bytes of raw base64 or of a `data:<mime>;base64,…` URL. */
private fun base64Bytes(encoded: String): ByteArray {
    val payload = if (encoded.startsWith("data:")) encoded.substringAfter(',') else encoded
    return android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
}
