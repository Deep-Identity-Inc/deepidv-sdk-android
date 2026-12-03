package com.deepidv.ui.capture.image

import com.deepidv.ui.capture.document.DocumentWindowLayout
import com.deepidv.ui.capture.document.GuideRect
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An ID card's capture frame as the overlay reports it on a [width]×[height] screen (iOS points at density 1). */
internal fun idCardWindow(width: Float, height: Float, aspect: Float = 1.586f): GuideRect {
    val drawn = DocumentWindowLayout.window(
        width, height, aspect, DocumentWindowLayout.SIDE_MARGIN_DP, DocumentWindowLayout.CENTER_OFFSET_DP,
    )
    return DocumentWindowLayout.windowGuide(drawn, width, height)
}

internal fun near(a: Double, b: Double, within: Double = 2.0): Boolean = abs(a - b) <= within

internal val PixelRect.midX: Double get() = (left + right) / 2.0
internal val PixelRect.midY: Double get() = (top + bottom) / 2.0

// Ports of the crop-math tests (1–5) of DocumentStillCropTests.swift. Android's
// coordinates run top-down like the screen's, so there is no bottom-up flip.
class DocumentStillCropTest {

    private val photoWidth = 2016
    private val photoHeight = 1512
    private val m = StillCrop.MARGIN

    // iOS: onAScreenShapedLikeThePhotoTheCropIsTheFrameWithItsMargin
    @Test
    fun `on a screen shaped like the photo the crop is the frame with its margin`() {
        // A 4:3 screen shows the 4:3 photo whole.
        val frame = GuideRect(0.2f, 0.25f, 0.8f, 0.65f, viewAspect = 4f / 3f)
        val crop = assertNotNull(StillCrop.cropRect(photoWidth, photoHeight, frame))
        assertTrue(near(crop.width.toDouble(), 2016 * 0.6 * (1 + 2 * m)), "width ${crop.width}")
        assertTrue(near(crop.height.toDouble(), 1512 * 0.4 * (1 + 2 * m)), "height ${crop.height}")
        assertTrue(near(crop.midX, 2016 * 0.5), "midX ${crop.midX}")
        // Top-down like the screen: the frame's centre, 0.45 down the screen, is
        // 0.45 down the photo (iOS checks 0.55 up, in Core Image's bottom-up space).
        assertTrue(near(crop.midY, 1512 * 0.45), "midY ${crop.midY}")
    }

    // iOS: onAWiderScreenTheCropFollowsWhatThePreviewShowed
    @Test
    fun `on a wider screen the crop follows what the preview showed`() {
        // A landscape iPad (1194 x 834) is wider than the 4:3 photo, so the preview
        // shows the photo's full width and the middle of its height.
        val screenWidth = 1194f
        val screenHeight = 834f
        val frame = idCardWindow(screenWidth, screenHeight)
        val crop = assertNotNull(StillCrop.cropRect(photoWidth, photoHeight, frame))
        val visibleHeight = 2016 / (1194.0 / 834.0)
        val scale = 2016 / screenWidth.toDouble()
        val drawn = DocumentWindowLayout.window(
            screenWidth, screenHeight, 1.586f,
            DocumentWindowLayout.SIDE_MARGIN_DP, DocumentWindowLayout.CENTER_OFFSET_DP,
        )
        assertTrue(near(crop.width.toDouble(), drawn.width * scale * (1 + 2 * m)), "width ${crop.width}")
        assertTrue(near(crop.height.toDouble(), drawn.height * scale * (1 + 2 * m)), "height ${crop.height}")
        // Centred across, and the frame's height stays a card's shape.
        assertTrue(near(crop.midX, 1008.0), "midX ${crop.midX}")
        assertTrue(near(crop.width.toDouble() / crop.height, 1.586, within = 0.01), "aspect")
        assertTrue(crop.height < visibleHeight)
        // Well short of the whole photo: what's around the frame is left out.
        assertTrue(crop.width < 2016 * 0.8)
    }

    // iOS: onANarrowerScreenTheSidesOfThePhotoAreLeftOut
    @Test
    fun `on a narrower screen the sides of the photo are left out`() {
        // A screen narrower than the photo: only the middle of the photo's width
        // was on screen.
        val frame = GuideRect(0.1f, 0.3f, 0.9f, 0.7f, viewAspect = 1.2f)
        val crop = assertNotNull(StillCrop.cropRect(photoWidth, photoHeight, frame))
        val visibleWidth = 1512 * 1.2
        assertTrue(near(crop.width.toDouble(), visibleWidth * 0.8 * (1 + 2 * m)), "width ${crop.width}")
        assertTrue(near(crop.height.toDouble(), 1512 * 0.4 * (1 + 2 * m)), "height ${crop.height}")
        assertTrue(near(crop.midX, 1008.0), "midX ${crop.midX}")
    }

    // iOS: theCropStaysInsideThePhoto
    @Test
    fun `the crop stays inside the photo`() {
        val frame = GuideRect(0f, 0f, 1f, 1f, viewAspect = 4f / 3f)
        assertEquals(PixelRect(0, 0, 2016, 1512), StillCrop.cropRect(photoWidth, photoHeight, frame))
    }

    // iOS: aPhotoTurnedDifferentlyFromTheScreenIsNotCut
    @Test
    fun `a photo turned differently from the screen is not cut`() {
        val portraitScreen = GuideRect(0.1f, 0.3f, 0.9f, 0.6f, viewAspect = 0.7f)
        assertNull(StillCrop.cropRect(photoWidth, photoHeight, portraitScreen))
        val degenerate = GuideRect(0f, 0f, 0f, 0f, viewAspect = 4f / 3f)
        assertNull(StillCrop.cropRect(photoWidth, photoHeight, degenerate))
    }

    @Test
    fun `without a frame or the screen's shape nothing is cut`() {
        assertNull(StillCrop.cropRect(photoWidth, photoHeight, null))
        assertNull(StillCrop.cropRect(photoWidth, photoHeight, GuideRect(0.2f, 0.25f, 0.8f, 0.65f)))
        assertNull(StillCrop.cropRect(photoWidth, photoHeight, GuideRect(0.2f, 0.25f, 0.8f, 0.65f, viewAspect = 0f)))
        assertNull(StillCrop.cropRect(0, 0, GuideRect(0.2f, 0.25f, 0.8f, 0.65f, viewAspect = 4f / 3f)))
    }

    @Test
    fun `an upright rectangle maps into each stored orientation`() {
        // Stored 400×300; upright it is 400×300 (0, 180) or 300×400 (90, 270).
        assertEquals(PixelRect(10, 20, 110, 70), StillCrop.uprightToStored(PixelRect(10, 20, 110, 70), 400, 300, 0))
        // 90: stored (x, y) shows at upright (H − y, x).
        assertEquals(PixelRect(20, 190, 70, 290), StillCrop.uprightToStored(PixelRect(10, 20, 110, 70), 400, 300, 90))
        assertEquals(PixelRect(290, 230, 390, 280), StillCrop.uprightToStored(PixelRect(10, 20, 110, 70), 400, 300, 180))
        // 270: stored (x, y) shows at upright (y, W − x).
        assertEquals(PixelRect(330, 10, 380, 110), StillCrop.uprightToStored(PixelRect(10, 20, 110, 70), 400, 300, 270))
        // Rotations are normalised.
        assertEquals(
            StillCrop.uprightToStored(PixelRect(10, 20, 110, 70), 400, 300, 270),
            StillCrop.uprightToStored(PixelRect(10, 20, 110, 70), 400, 300, -90),
        )
    }

    @Test
    fun `a sideways photo stands upright with its sides swapped`() {
        assertEquals(4032 to 3024, StillCrop.uprightSize(4032, 3024, 0))
        assertEquals(3024 to 4032, StillCrop.uprightSize(4032, 3024, 90))
        assertEquals(4032 to 3024, StillCrop.uprightSize(4032, 3024, 180))
        assertEquals(3024 to 4032, StillCrop.uprightSize(4032, 3024, 270))
    }
}
