package com.deepidv.ui.capture.image

import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.LumaPlane
import com.deepidv.ui.capture.document.GuideRect

/**
 * Turns a captured document frame into the upload-ready [FileInput].
 *
 * A seam so the capture model can be driven in tests with canned bytes. Runs
 * synchronously; callers invoke it on their background work context.
 */
internal fun interface DocumentStillEncoding {
    /**
     * [window] is the capture frame drawn on screen when the photo was taken,
     * `null` when it isn't known.
     *
     * @throws DeepIDVException when the frame holds nothing encodable.
     */
    fun encode(frame: CameraFrame, window: GuideRect?): FileInput
}

/**
 * Crops the captured photo to the capture frame the document was lined up in,
 * upright, and JPEG-encodes it through [codec].
 *
 * The photo uploaded is what was inside the frame on screen, not the whole
 * camera view: with the front camera the person holding the card is often in
 * view behind it, and a face beside the card can be matched in place of the
 * card's portrait by the server's face checks. The crop is a plain cut of the
 * camera's pixels, turned upright and never enlarged. Only when the frame isn't
 * known (or the screen showed the photo turned) is the photo sent whole.
 *
 * The camera hands the still over as stored, sensor-side up, with the clockwise
 * turn that stands it upright in [CameraFrame.jpegRotation]; the crop is worked
 * out on the upright photo and mapped into the stored pixels, so only that
 * region is decoded.
 */
internal class DocumentStillEncoder(private val codec: ImageCodec) : DocumentStillEncoding {

    companion object {
        /** The longest side uploaded: a 12 MP photo's, so a cut of the photo keeps every pixel taken. */
        const val STILL_MAX_DIMENSION: Int = 4032

        /** The full-resolution photo is re-encoded close to the camera's own quality. */
        const val STILL_JPEG_QUALITY: Int = 92

        /** Quality for an analysis frame (colour or grey) sent when the shutter failed. */
        const val FALLBACK_JPEG_QUALITY: Int = 80
    }

    override fun encode(frame: CameraFrame, window: GuideRect?): FileInput {
        frame.jpeg?.let { return encodeStill(it, StillCrop.normalised(frame.jpegRotation), window) }

        frame.color?.let { color ->
            val (uprightWidth, uprightHeight) = StillCrop.uprightSize(color.width, color.height, color.rotationDegrees)
            val crop = StillCrop.cropRect(uprightWidth, uprightHeight, window)?.let {
                StillCrop.uprightToStored(it, color.width, color.height, color.rotationDegrees)
            }
            return encoded(codec.encodeColor(color, crop, 0, STILL_MAX_DIMENSION, FALLBACK_JPEG_QUALITY))
        }

        frame.luma?.let { return encodeLuma(it, window) }

        throw DeepIDVException.captureFailed("The captured frame held no image data.")
    }

    private fun encodeStill(jpeg: ByteArray, rotation: Int, window: GuideRect?): FileInput {
        val crop = window?.let {
            val (storedWidth, storedHeight) = codec.jpegSize(jpeg) ?: throw unableToEncode()
            val (uprightWidth, uprightHeight) = StillCrop.uprightSize(storedWidth, storedHeight, rotation)
            StillCrop.cropRect(uprightWidth, uprightHeight, it)?.let { upright ->
                StillCrop.uprightToStored(upright, storedWidth, storedHeight, rotation)
            }
        }
        // Already upright and nothing to cut: the camera's own bytes, untouched.
        if (crop == null && rotation == 0) return FileInput.Bytes(jpeg)
        return encoded(codec.transcode(jpeg, crop, rotation, STILL_MAX_DIMENSION, STILL_JPEG_QUALITY))
    }

    /**
     * The last resort, when the shutter failed and no colour frame came by on
     * this side: the grey analysis frame, already upright, cut to [window] like
     * every other photo so nothing beside the card (a face) goes with it.
     */
    private fun encodeLuma(plane: LumaPlane, window: GuideRect?): FileInput {
        val area = StillCrop.cropRect(plane.width, plane.height, window) ?: PixelRect(0, 0, plane.width, plane.height)
        // NV21 halves the chroma, so both sides are made even.
        val width = area.width and 1.inv()
        val height = area.height and 1.inv()
        if (width < 2 || height < 2) throw unableToEncode()
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val luma = plane.at(area.left + x, area.top + y)
                pixels[y * width + x] = (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
            }
        }
        val grey = ColorFrame(width, height, 0, Nv21.fromArgb(pixels, width, height), 0L)
        return encoded(codec.encodeColor(grey, null, 0, STILL_MAX_DIMENSION, FALLBACK_JPEG_QUALITY))
    }

    private fun encoded(bytes: ByteArray?): FileInput = FileInput.Bytes(bytes ?: throw unableToEncode())

    private fun unableToEncode() = DeepIDVException.captureFailed("Unable to encode the captured image.")
}
