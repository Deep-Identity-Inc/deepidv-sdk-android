package com.deepidv.ui.capture.camerax

import com.deepidv.DocumentCamera
import com.deepidv.ui.capture.image.PhotoSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

// Android-only decisions behind the document camera (no iOS counterparts: AVFoundation
// fails on a missing lens, and needs no hand-made unmirroring or colour throttle).
class DocumentCameraSetupTest {

    @Test
    fun `a missing lens falls back to the other`() {
        assertEquals(Lens.BACK, lensFor(DocumentCamera.FRONT, hasFront = false, hasBack = true))
        assertEquals(Lens.FRONT, lensFor(DocumentCamera.BACK, hasFront = true, hasBack = false))
        assertNull(lensFor(DocumentCamera.FRONT, hasFront = false, hasBack = false))
        assertEquals(Lens.FRONT, lensFor(DocumentCamera.FRONT, hasFront = true, hasBack = true))
        assertEquals(Lens.BACK, lensFor(DocumentCamera.BACK, hasFront = true, hasBack = true))
    }

    @Test
    fun `only an old front preview is flipped by hand`() {
        assertTrue(previewNeedsManualUnmirror(Lens.FRONT, 32))
        assertFalse(previewNeedsManualUnmirror(Lens.FRONT, 33))
        assertFalse(previewNeedsManualUnmirror(Lens.BACK, 24))
    }

    @Test
    fun `colour copies come at most five times a second`() {
        assertTrue(colourDue(null, 0, 200.milliseconds))
        assertFalse(colourDue(0, 199_000_000, 200.milliseconds))
        assertTrue(colourDue(0, 200_000_000, 200.milliseconds))
    }

    @Test
    fun `the largest still kept is twelve megapixels`() {
        val offered = listOf(4000 to 3000, 8000 to 6000, 4032 to 3024, 1920 to 1440)
        val kept = PhotoSize.largestFirst(offered, PhotoSize.MAX_PIXELS)
        assertEquals(4032 to 3024, kept.first())
        assertEquals(listOf(4032 to 3024, 4000 to 3000, 1920 to 1440), kept)
        assertEquals(PhotoSize.largest(offered), kept.first())
    }
}
