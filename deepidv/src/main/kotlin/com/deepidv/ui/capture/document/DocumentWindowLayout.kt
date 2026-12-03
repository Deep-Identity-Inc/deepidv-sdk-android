package com.deepidv.ui.capture.document

import androidx.compose.ui.geometry.Rect
import com.deepidv.DocumentType

/**
 * The geometry of the window the document is framed in on the capture screen.
 *
 * Pure: pixels in, pixels (or a normalised [GuideRect]) out, so the overlay that
 * draws the window and the model that measures against it cannot drift apart.
 * The `_DP` constants are density-independent; callers convert them to pixels.
 */
internal object DocumentWindowLayout {
    /** Corner radius of the window. */
    const val RADIUS_DP = 18f

    /**
     * The widest the window gets, as a share of the screen width. Large, so a card
     * that fills it is close enough for a sharp photo and a confident read.
     */
    const val MAX_WINDOW_WIDTH = 0.8f

    /**
     * The tallest the window gets, as a share of the screen height, leaving room
     * for the words above and the note below.
     */
    const val MAX_WINDOW_HEIGHT = 0.56f

    /** Room on each side of the window. */
    const val SIDE_MARGIN_DP = 28f

    /** How far below the screen's middle the window's centre sits. */
    const val CENTER_OFFSET_DP = 12f

    /**
     * The window for a document of [aspect] (width ÷ height) on a screen
     * [width]×[height] pixels: as wide as fits inside [sideMargin] on each side,
     * no wider than [MAX_WINDOW_WIDTH] and no taller than [MAX_WINDOW_HEIGHT] of
     * the screen, centred horizontally and [centerOffset] below the middle.
     */
    fun window(width: Float, height: Float, aspect: Float, sideMargin: Float, centerOffset: Float): Rect {
        var windowWidth = minOf(width - sideMargin * 2, width * MAX_WINDOW_WIDTH)
        var windowHeight = windowWidth / aspect
        if (windowHeight > height * MAX_WINDOW_HEIGHT) {
            windowHeight = height * MAX_WINDOW_HEIGHT
            windowWidth = windowHeight * aspect
        }
        val left = (width - windowWidth) / 2
        val top = height * 0.5f + centerOffset - windowHeight / 2
        return Rect(left, top, left + windowWidth, top + windowHeight)
    }

    /** [window] on a [width]×[height] screen, normalised to it, carrying the screen's shape. */
    fun windowGuide(window: Rect, width: Float, height: Float): GuideRect = GuideRect(
        left = window.left / width,
        top = window.top / height,
        right = window.right / width,
        bottom = window.bottom / height,
        viewAspect = width / height,
    )

    /** The window's shape for [type]: a passport data page, or an ID-1 card for every other type. */
    fun guideAspect(type: DocumentType): Float = if (type == DocumentType.PASSPORT) 1.42f else 1.586f
}
