package com.deepidv.ui.capture.image

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// The pure arithmetic behind AndroidImageCodec; the bitmap work itself is device-only.
class AndroidImageCodecTest {

    @Test
    fun `a decode is subsampled only while the long edge stays at or above the target`() {
        assertEquals(1, sampleSizeFor(4032, 3024, 4032))
        assertEquals(1, sampleSizeFor(4032, 3024, 2500))
        assertEquals(2, sampleSizeFor(4032, 3024, 2016))
        assertEquals(4, sampleSizeFor(4032, 3024, 1000))
        assertEquals(1, sampleSizeFor(800, 600, 2000))
        assertEquals(1, sampleSizeFor(0, 0, 100))
        assertEquals(1, sampleSizeFor(800, 600, 0))
    }

    @Test
    fun `a colour crop starts on even pixels and stays inside the frame`() {
        assertEquals(PixelRect(10, 20, 110, 220), evenCrop(PixelRect(11, 21, 109, 219), 640, 480))
        assertEquals(PixelRect(0, 0, 640, 480), evenCrop(null, 640, 480))
        assertEquals(PixelRect(0, 0, 640, 480), evenCrop(PixelRect(-5, -3, 700, 500), 640, 480))
        assertNull(evenCrop(PixelRect(700, 0, 800, 100), 640, 480))
        assertNull(evenCrop(PixelRect(10, 10, 10, 50), 640, 480))
    }
}
