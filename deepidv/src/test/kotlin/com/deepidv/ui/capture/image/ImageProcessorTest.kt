package com.deepidv.ui.capture.image

import kotlin.test.Test
import kotlin.test.assertEquals

// Also covers DocumentImageProcessorTests.swift (its six scaledSize cases are
// the same as these; the document still encoder reuses ImageProcessor.scaledSize).
class ImageProcessorTest {

    @Test
    fun `a landscape image is bounded by its width`() {
        assertEquals(2000 to 1500, ImageProcessor.scaledSize(4000, 3000))
    }

    @Test
    fun `a portrait image is bounded by its height`() {
        assertEquals(1500 to 2000, ImageProcessor.scaledSize(3000, 4000))
    }

    @Test
    fun `a square image stays square`() {
        assertEquals(2000 to 2000, ImageProcessor.scaledSize(4096, 4096))
    }

    @Test
    fun `a small image is left alone rather than stretched`() {
        assertEquals(640 to 480, ImageProcessor.scaledSize(640, 480))
    }

    @Test
    fun `an image already at the cap is untouched`() {
        assertEquals(2000 to 1200, ImageProcessor.scaledSize(2000, 1200))
    }

    @Test
    fun `a degenerate size resolves to nothing instead of throwing`() {
        assertEquals(0 to 0, ImageProcessor.scaledSize(0, 1080))
        assertEquals(0 to 0, ImageProcessor.scaledSize(1920, -1))
        assertEquals(0 to 0, ImageProcessor.scaledSize(1920, 1080, maxDimension = 0))
    }

    @Test
    fun `an extreme aspect never rounds an edge away to nothing`() {
        val (width, height) = ImageProcessor.scaledSize(8000, 3)

        assertEquals(2000, width)
        assertEquals(1, height)
    }
}
