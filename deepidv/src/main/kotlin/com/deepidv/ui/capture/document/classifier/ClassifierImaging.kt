package com.deepidv.ui.capture.document.classifier

import com.deepidv.FileInput
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.document.GuideRect
import com.deepidv.ui.capture.document.NormRect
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
     * classifier's box comes back in. For the debug log only; `null` when
     * unknown.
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
     * `null` when it can't be measured.
     */
    fun sharpness(photo: FileInput, frameWidth: Int, frameHeight: Int, window: GuideRect?): Double?

    /** The photo turned 180°. */
    fun turnedOver(photo: FileInput): FileInput?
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
        if (window == null || photoWidth <= 0 || photoHeight <= 0) return frameWidth.toDouble()
        val crop = StillCrop.cropRect(frameWidth, frameHeight, window) ?: return frameWidth.toDouble()
        // The photo was cut when its shape is the frame's, not the camera's.
        val photoAspect = photoWidth.toDouble() / photoHeight
        val cutAspect = crop.width.toDouble() / crop.height
        val wholeAspect = frameWidth.toDouble() / frameHeight
        return if (abs(photoAspect - cutAspect) < abs(photoAspect - wholeAspect)) {
            crop.width.toDouble()
        } else {
            frameWidth.toDouble()
        }
    }
}
