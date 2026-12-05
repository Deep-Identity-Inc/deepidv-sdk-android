package com.deepidv.ui.capture.document.classifier

import com.deepidv.FileInput
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.document.GuideRect
import com.deepidv.ui.capture.document.NormRect
import com.deepidv.ui.capture.image.PixelRect
import com.deepidv.ui.capture.image.StillCrop
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A frame cut out and copied for the classifier, so the camera's buffer goes
 * straight back to its pool: the upright crop as JPEG, at most
 * [ClassifierImages.DETECT_SIDE] pixels on its longest side, at
 * [ClassifierImages.DETECT_QUALITY].
 */
internal class PreparedFrame(val jpeg: ByteArray)

/**
 * The image work behind the classifier. Synchronous: callers run all of it on
 * their background work context.
 *
 * Never throws: an image that can't be read, cut or encoded is `null`. The
 * scanner still survives an implementation that breaks this (it switches the
 * classifier off for the side), but the photo is then left as the still.
 */
internal interface ClassifierImaging {
    /**
     * Cuts the card out of [frame] and copies it, at most
     * [ClassifierImages.DETECT_SIDE] pixels on the longest side. [box] is the
     * detector's box in the upright frame (top-left origin); without one the
     * middle of the frame is used. `null` when it can't be encoded.
     */
    fun prepare(frame: ColorFrame, box: NormRect?): PreparedFrame?

    /**
     * The prepared frame's width and height in pixels, the space the
     * classifier's box comes back in. Places that box in the frame, so a frame
     * the detector misses can be measured on it, and sizes the debug log's
     * account of the call. `null` when unknown, which leaves the box unused:
     * an implementation must give the size for the fallback to work.
     */
    fun imageSize(frame: PreparedFrame): Pair<Int, Int>? = null

    /** The prepared frame turned clockwise by [rotation] degrees (0 or 180), as plain base64 JPEG. */
    fun detectImage(frame: PreparedFrame, rotation: Int): String?

    /**
     * A frame kept as a candidate photo or extra frame, upright and at most
     * [ClassifierImages.KEPT_SIDE] px: cut to the capture frame on screen, like
     * the photo. Without a [window] the whole frame is kept (iOS corrects the
     * perspective to the card's quad instead; Android has no quad).
     */
    fun keptFrame(frame: ColorFrame, window: GuideRect?): FileInput?

    /**
     * The photo's sharpness on the same scale as the video frames, which are
     * [frameWidth]×[frameHeight] (upright) and were cut to [window] when kept.
     * Scored inside [box] (normalised in the upright video frame) when given:
     * the classifier's box the capture frame was measured on, so the still and
     * the kept frames are scored on the same area. Otherwise inside the card
     * the detector finds in the photo, or the middle 90 %. `null` when it
     * can't be measured.
     */
    fun sharpness(photo: FileInput, frameWidth: Int, frameHeight: Int, window: GuideRect?, box: NormRect? = null): Double?

    /** The photo turned 180°. */
    fun turnedOver(photo: FileInput): FileInput?
}

/**
 * What a call sends: the [prepared] image's size, the space the answer's box is
 * in, where it was cut from [color] (around [box], or the middle) and how it
 * was turned. Places the answer's box in the frame, and describes the call in
 * the debug log. Builds no string.
 */
internal fun ClassifierImaging.sentImage(prepared: PreparedFrame, color: ColorFrame, box: NormRect?, rotation: Int): SentImage {
    val (width, height) = imageSize(prepared) ?: (0 to 0)
    val (uprightWidth, uprightHeight) = StillCrop.uprightSize(color.width, color.height, color.rotationDegrees)
    val aspect = if (uprightHeight > 0) uprightWidth.toDouble() / uprightHeight else 1.0
    return SentImage(width, height, ClassifierImages.cropRect(box, aspect), rotation)
}

/** The sizes, qualities and geometry of the images the classifier sees. */
internal object ClassifierImages {
    /** Longest side of a frame sent to the classifier. Never upscaled. */
    const val DETECT_SIDE: Int = 1280

    /** JPEG quality of a frame sent to the classifier. */
    const val DETECT_QUALITY: Int = 80

    /** The margin added around the detector's box, as a share of the box on each side. */
    const val DETECT_MARGIN: Double = 0.25

    /** Longest side of a kept frame. */
    const val KEPT_SIDE: Int = 2000

    /** JPEG quality of a kept frame and of a turned-over photo. */
    const val KEPT_QUALITY: Int = 92

    /**
     * The crop for the classifier, normalised with a top-left origin: [box]
     * grown by [DETECT_MARGIN] on each side and clamped to the frame, or a
     * card-shaped area across 90 % of the width in the middle of a frame
     * [frameAspect] (width/height) wide.
     */
    fun cropRect(box: NormRect?, frameAspect: Double): NormRect {
        if (box == null || !(box.width > 0) || !(box.height > 0)) {
            val width = 0.9
            val height = min(1.0, width * frameAspect / 1.586)
            val top = (1 - height) / 2
            return NormRect(0.05, top, 0.05 + width, top + height)
        }
        val dx = box.width * DETECT_MARGIN
        val dy = box.height * DETECT_MARGIN
        return NormRect(
            left = max(0.0, box.left - dx),
            top = max(0.0, box.top - dy),
            right = min(1.0, box.right + dx),
            bottom = min(1.0, box.bottom + dy),
        )
    }

    /**
     * The width the photo is scaled to before it is scored, so the card in it is
     * as many pixels across as in a video frame [frameWidth]×[frameHeight] big:
     * the capture frame's width in that video frame when the photo was cut to
     * the frame, or the video frame's whole width when the photo was sent whole.
     * A photo cut to the frame and scaled to the whole width would be enlarged,
     * and score lower than it is. 0 for an empty video frame.
     */
    fun scoringWidth(photoWidth: Int, photoHeight: Int, frameWidth: Int, frameHeight: Int, window: GuideRect?): Double {
        if (frameWidth <= 0 || frameHeight <= 0) return 0.0
        val cut = cutOf(photoWidth, photoHeight, frameWidth, frameHeight, window)
        return (cut?.width ?: frameWidth).toDouble()
    }

    /**
     * [box], normalised in the upright video frame [frameWidth]×[frameHeight],
     * as a box in the photo: the same when the photo was sent whole, placed in
     * the cut (by the video frame's pixels) and clamped to it when the photo
     * was cut to [window] — the same decision [scoringWidth] makes.
     */
    fun boxInPhoto(box: NormRect, photoWidth: Int, photoHeight: Int, frameWidth: Int, frameHeight: Int, window: GuideRect?): NormRect {
        if (frameWidth <= 0 || frameHeight <= 0) return box
        val cut = cutOf(photoWidth, photoHeight, frameWidth, frameHeight, window) ?: return box
        fun x(share: Double) = ((share * frameWidth - cut.left) / cut.width).coerceIn(0.0, 1.0)
        fun y(share: Double) = ((share * frameHeight - cut.top) / cut.height).coerceIn(0.0, 1.0)
        return NormRect(x(box.left), y(box.top), x(box.right), y(box.bottom))
    }

    /** Where the photo was cut from the video frame, when it was cut to [window]; `null` when sent whole. */
    private fun cutOf(photoWidth: Int, photoHeight: Int, frameWidth: Int, frameHeight: Int, window: GuideRect?): PixelRect? {
        if (window == null || photoWidth <= 0 || photoHeight <= 0) return null
        val crop = StillCrop.cropRect(frameWidth, frameHeight, window) ?: return null
        // The photo was cut when its shape is the frame's, not the camera's.
        val photoAspect = photoWidth.toDouble() / photoHeight
        val cutAspect = crop.width.toDouble() / crop.height
        val wholeAspect = frameWidth.toDouble() / frameHeight
        return if (abs(photoAspect - cutAspect) < abs(photoAspect - wholeAspect)) crop else null
    }
}
