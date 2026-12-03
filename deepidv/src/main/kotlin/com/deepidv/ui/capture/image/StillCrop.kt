package com.deepidv.ui.capture.image

import com.deepidv.ui.capture.document.GuideRect
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Where the capture frame drawn on screen falls in a photo, and how an upright
 * rectangle maps into an image stored turned.
 */
internal object StillCrop {

    /**
     * Room kept around the frame on each side, as a share of its size, so a card
     * held a little larger than the frame keeps its edges.
     */
    const val MARGIN: Double = 0.08

    /**
     * The part of an upright [imageWidth]×[imageHeight] image that was inside
     * [window] on screen, grown by [MARGIN], in whole pixels and kept inside the
     * image. The preview fills the screen, so it shows the image's full height
     * and the middle of its width when the image is wider than the screen, and
     * the reverse.
     *
     * Null when the window or the screen's shape is unknown or degenerate, and
     * when the image and the screen are turned differently (one landscape, one
     * portrait), as then the screen didn't show this image the way it is held.
     */
    fun cropRect(imageWidth: Int, imageHeight: Int, window: GuideRect?): PixelRect? {
        if (window == null || imageWidth <= 0 || imageHeight <= 0) return null
        val screenAspect = window.viewAspect?.toDouble() ?: return null
        val windowWidth = window.width.toDouble()
        val windowHeight = window.height.toDouble()
        if (!(screenAspect > 0) || !(windowWidth > 0) || !(windowHeight > 0)) return null
        val imageAspect = imageWidth.toDouble() / imageHeight
        if ((imageAspect >= 1) != (screenAspect >= 1)) return null

        var x = window.left - windowWidth * MARGIN
        var y = window.top - windowHeight * MARGIN
        var width = windowWidth * (1 + 2 * MARGIN)
        var height = windowHeight * (1 + 2 * MARGIN)
        if (imageAspect > screenAspect) {
            val visible = screenAspect / imageAspect
            x = 0.5 + (x - 0.5) * visible
            width *= visible
        } else {
            val visible = imageAspect / screenAspect
            y = 0.5 + (y - 0.5) * visible
            height *= visible
        }
        // Whole pixels covering the rectangle (CGRect.integral), then kept inside the image.
        val crop = PixelRect(
            left = max(0, floor(x * imageWidth).toInt()),
            top = max(0, floor(y * imageHeight).toInt()),
            right = min(imageWidth, ceil((x + width) * imageWidth).toInt()),
            bottom = min(imageHeight, ceil((y + height) * imageHeight).toInt()),
        )
        return if (crop.isEmpty) null else crop
    }

    /**
     * [rect], measured on the upright image, re-expressed in the pixels of an
     * image stored [storedWidth]×[storedHeight] that [rotation] clockwise
     * degrees stand upright.
     */
    fun uprightToStored(rect: PixelRect, storedWidth: Int, storedHeight: Int, rotation: Int): PixelRect {
        val (l, t, r, b) = rect
        return when (normalised(rotation)) {
            90 -> PixelRect(t, storedHeight - r, b, storedHeight - l)
            180 -> PixelRect(storedWidth - r, storedHeight - b, storedWidth - l, storedHeight - t)
            270 -> PixelRect(storedWidth - b, l, storedWidth - t, r)
            else -> rect
        }
    }

    /** The size of an image stored [storedWidth]×[storedHeight] once [rotation] stands it upright. */
    fun uprightSize(storedWidth: Int, storedHeight: Int, rotation: Int): Pair<Int, Int> =
        if (isSideways(rotation)) storedHeight to storedWidth else storedWidth to storedHeight

    /** [rotation] as 0, 90, 180 or 270. */
    fun normalised(rotation: Int): Int = ((rotation % 360) + 360) % 360

    private fun isSideways(rotation: Int): Boolean = normalised(rotation).let { it == 90 || it == 270 }
}
