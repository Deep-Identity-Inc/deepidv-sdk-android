package com.deepidv.ui.capture.image

import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.LumaPlane

/** A rectangle of whole pixels, origin top-left; [right] and [bottom] are exclusive. */
internal data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isEmpty: Boolean get() = width <= 0 || height <= 0
}

/**
 * The JPEG and bitmap work behind document capture, as one seam.
 *
 * Android decodes with `BitmapRegionDecoder` and `Bitmap`; tests decode with
 * `javax.imageio`, so the crop, rotation and scaling run on a plain JVM against
 * real JPEGs. Every method returns `null` rather than throwing when the image
 * cannot be read or written. Rotations are clockwise degrees, multiples of 90.
 */
internal interface ImageCodec {

    /** The width and height of [jpeg] as stored (before any rotation); null when unreadable. */
    fun jpegSize(jpeg: ByteArray): Pair<Int, Int>?

    /**
     * Decodes [storedCrop] of [jpeg] (the whole image when null), turns it
     * clockwise by [rotation], shrinks its long edge to [maxDimension] (never
     * enlarging it) and encodes it at [quality] (0–100).
     */
    fun transcode(jpeg: ByteArray, storedCrop: PixelRect?, rotation: Int, maxDimension: Int, quality: Int): ByteArray?

    /**
     * Cuts [storedCrop] out of [frame] in its sensor orientation (the whole
     * frame when null), turns it upright by `frame.rotationDegrees +
     * [extraRotation]`, shrinks its long edge to [maxDimension] (never
     * enlarging it) and encodes it at [quality].
     */
    fun encodeColor(frame: ColorFrame, storedCrop: PixelRect?, extraRotation: Int, maxDimension: Int, quality: Int): ByteArray?

    /**
     * The brightness of [jpeg] turned clockwise by [rotation] and scaled to
     * [targetWidth] (height in proportion); luma = 0.299R + 0.587G + 0.114B.
     */
    fun lumaOf(jpeg: ByteArray, rotation: Int, targetWidth: Int): LumaPlane?
}
