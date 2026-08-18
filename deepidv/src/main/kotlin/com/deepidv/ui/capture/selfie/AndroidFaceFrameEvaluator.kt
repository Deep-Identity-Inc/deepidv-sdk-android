package com.deepidv.ui.capture.selfie

import android.graphics.Bitmap
import android.media.FaceDetector
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.LumaPlane
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Finds faces with the detector that has shipped in the platform since API 1.
 *
 * Old, but present on every device and free of any dependency — and the job here
 * is only framing, not recognition: is there one face, is it big enough, is it
 * roughly centred. The server does the part that has to be right.
 *
 * Two constraints come from the platform detector itself. It only accepts
 * `RGB_565` bitmaps, and it wants an even width, so the greyscale plane is
 * copied into one at a reduced size before every call.
 */
internal class AndroidFaceFrameEvaluator(
    /** Longest edge of the bitmap handed to the detector. */
    private val analysisSize: Int = 320,
    /** Detector confidence below which a face is treated as noise. */
    private val minConfidence: Float = 0.4f,
) : FaceFrameEvaluator {

    override fun quality(frame: CameraFrame): FaceQuality {
        val plane = frame.luma ?: return NO_FACE
        val bitmap = greyscaleBitmap(plane) ?: return NO_FACE

        val faces = arrayOfNulls<FaceDetector.Face>(MAX_FACES)
        val found = try {
            FaceDetector(bitmap.width, bitmap.height, MAX_FACES).findFaces(bitmap, faces)
        } catch (e: IllegalArgumentException) {
            0
        } finally {
            bitmap.recycle()
        }

        val confident = (0 until found)
            .mapNotNull { faces[it] }
            .filter { it.confidence() >= minConfidence }
        if (confident.isEmpty()) return NO_FACE

        // Largest by eye separation: with two people in frame the one holding the
        // phone is nearer the lens, and that is the one being asked to centre.
        val face = confident.maxBy { it.eyesDistance() }
        val midpoint = android.graphics.PointF().also { face.getMidPoint(it) }

        val offsetX = midpoint.x / bitmap.width - 0.5
        val offsetY = midpoint.y / bitmap.height - 0.5
        return FaceQuality(
            faceCount = confident.size,
            // The detector reports the distance between the eyes, not a bounding
            // box. Across adult faces the head is a little over twice that wide,
            // which is close enough to gate "far away" against.
            faceWidthRatio = (face.eyesDistance() * EYES_TO_FACE_WIDTH) / bitmap.width,
            centerOffset = sqrt(offsetX * offsetX + offsetY * offsetY),
        )
    }

    /** Copies the luminance plane into a reduced `RGB_565` bitmap with an even width. */
    private fun greyscaleBitmap(plane: LumaPlane): Bitmap? {
        if (plane.width < 2 || plane.height < 2) return null

        val step = max(1, max(plane.width, plane.height) / analysisSize)
        val width = (plane.width / step) and 1.inv()
        val height = plane.height / step
        if (width < 2 || height < 2) return null

        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val luma = plane.at(x * step, y * step)
                pixels[row + x] = 0xFF shl 24 or (luma shl 16) or (luma shl 8) or luma
            }
        }
        return try {
            Bitmap.createBitmap(pixels, width, height, Bitmap.Config.RGB_565)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        val NO_FACE = FaceQuality(faceCount = 0)

        /** Enough to notice a second person; more would only cost time per frame. */
        const val MAX_FACES = 3

        const val EYES_TO_FACE_WIDTH = 2.2
    }
}
