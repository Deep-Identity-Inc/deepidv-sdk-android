package com.deepidv.classifier

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptureFramePickerTest {
    private fun kept(time: Double, sharpness: Double?): BufferedFrame<String> =
        BufferedFrame(time = time, frame = "f$time", sharpness = sharpness)

    @Test
    fun `the constants match the web capture`() {
        assertEquals(5, CaptureFramePicker.CAPACITY)
        assertEquals(0.25, CaptureFramePicker.INTERVAL)
        assertEquals(1.2, CaptureFramePicker.CAPTURE_WINDOW)
        assertEquals(0.5, CaptureFramePicker.SHUTTER_WINDOW)
        assertEquals(2, CaptureFramePicker.EXTRA_COUNT)
        assertEquals(0.2, CaptureFramePicker.MINIMUM_GAP)
        assertEquals(92, CaptureFramePicker.EXTRA_JPEG_QUALITY)
    }

    @Test
    fun `a card pulled away at the end of the hold keeps the sharp early frame`() {
        // The hold runs 8.15-9.35 s; sharpness falls as the device moves.
        val ring = listOf(
            kept(8.25, 820.0), kept(8.5, 790.0), kept(8.75, 610.0), kept(9.0, 240.0), kept(9.25, 150.0),
        )
        val (main, extras) = CaptureFramePicker.pick(ring + kept(9.35, 120.0), now = 9.35)
        assertEquals(8.25, main?.time)
        assertEquals(listOf(8.5, 8.75), extras.map { it.time })
    }

    @Test
    fun `a steady card usually picks the newest`() {
        val ring = listOf(
            kept(8.25, 800.0), kept(8.5, 805.0), kept(8.75, 810.0), kept(9.0, 812.0), kept(9.25, 815.0),
        )
        assertEquals(9.35, CaptureFramePicker.pick(ring + kept(9.35, 818.0), now = 9.35).main?.time)
    }

    @Test
    fun `the shutter looks back half a second only`() {
        val ring = listOf(kept(8.25, 999.0), kept(9.0, 300.0), kept(9.25, 310.0))
        val picked = CaptureFramePicker.pick(
            ring + kept(9.35, 305.0), now = 9.35, window = CaptureFramePicker.SHUTTER_WINDOW,
        )
        assertEquals(9.25, picked.main?.time)
    }

    @Test
    fun `a tie or unscored frames pick the newest`() {
        assertEquals(0.3, CaptureFramePicker.pick(listOf(kept(0.1, 500.0), kept(0.3, 500.0)), now = 0.4).main?.time)
        assertEquals(0.3, CaptureFramePicker.pick(listOf(kept(0.1, null), kept(0.3, null)), now = 0.4).main?.time)
        // A scored frame beats an unscored one.
        assertEquals(0.1, CaptureFramePicker.pick(listOf(kept(0.1, 1.0), kept(0.3, null)), now = 0.4).main?.time)
    }

    @Test
    fun `extras are never within the gap of the photo or each other`() {
        val all = listOf(
            kept(1.0, 10.0), kept(1.1, 9.0), kept(1.2, 8.0), kept(1.3, 7.0), kept(1.5, 6.0), kept(1.7, 5.0),
        )
        val (main, extras) = CaptureFramePicker.pick(all, now = 1.8)
        val picked = listOf(main!!) + extras
        for ((i, a) in picked.withIndex()) {
            for (b in picked.drop(i + 1)) {
                assertTrue(abs(a.time - b.time) >= CaptureFramePicker.MINIMUM_GAP - 1e-9)
            }
        }
        assertEquals(2, extras.size)
    }

    @Test
    fun `fewer candidates than extras give fewer extras`() {
        val (main, extras) = CaptureFramePicker.pick(listOf(kept(1.0, 10.0), kept(1.1, 9.0)), now = 1.2)
        assertEquals(1.0, main?.time)
        assertTrue(extras.isEmpty(), "the only other frame is too close")
    }

    @Test
    fun `nothing in the window picks nothing`() {
        assertNull(CaptureFramePicker.pick(listOf(kept(0.1, 5.0)), now = 5.0).main)
        assertTrue(CaptureFramePicker.pick(emptyList<BufferedFrame<String>>(), now = 5.0).extras.isEmpty())
    }

    @Test
    fun `a kept frame replaces the still only when it is half again as sharp`() {
        assertEquals(1.5, CaptureFramePicker.STILL_REPLACEMENT_FACTOR)
        assertTrue(CaptureFramePicker.prefersKeptFrame(stillSharpness = 100.0, keptSharpness = 150.0))
        assertFalse(CaptureFramePicker.prefersKeptFrame(stillSharpness = 100.0, keptSharpness = 149.0))
        // Keep the still unless both were scored.
        assertFalse(CaptureFramePicker.prefersKeptFrame(stillSharpness = null, keptSharpness = 900.0))
        assertFalse(CaptureFramePicker.prefersKeptFrame(stillSharpness = 100.0, keptSharpness = null))
    }
}
