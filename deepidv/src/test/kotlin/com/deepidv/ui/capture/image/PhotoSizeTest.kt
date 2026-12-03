package com.deepidv.ui.capture.image

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Ports of PhotoSizeTests.swift.
class PhotoSizeTest {

    // iOS: theLargestPhotoSizeIsTakenUpTo12MP
    @Test
    fun `the largest photo size is taken up to 12 MP`() {
        val iPadFront = listOf(2016 to 1512, 4032 to 3024)
        assertEquals(4032 to 3024, PhotoSize.largest(iPadFront))
        // A 48 MP camera's largest size is passed over for its 12 MP one.
        val iPhonePro = listOf(4032 to 3024, 8064 to 6048, 1920 to 1440)
        assertEquals(4032 to 3024, PhotoSize.largest(iPhonePro))
        // An older camera keeps the largest it has.
        assertEquals(3264 to 2448, PhotoSize.largest(listOf(3264 to 2448)))
    }

    // iOS: noPhotoSizeIsPickedWhenNoneFits
    @Test
    fun `no photo size is picked when none fits`() {
        assertNull(PhotoSize.largest(emptyList()))
        assertNull(PhotoSize.largest(listOf(8064 to 6048, 0 to 0)))
    }

    // iOS: aCutOfA12MPPhotoIsNotShrunk
    @Test
    fun `a cut of a 12 MP photo is not shrunk`() {
        assertEquals(4032 to 3024, ImageProcessor.scaledSize(4032, 3024, DocumentStillEncoder.STILL_MAX_DIMENSION))
    }
}
