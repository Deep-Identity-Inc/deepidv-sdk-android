package com.deepidv.ui.workflow.steps

import kotlin.test.Test
import kotlin.test.assertEquals

class SubmittingStepTest {

    @Test
    fun `a 12 MP still is decoded at a quarter`() {
        assertEquals(4, thumbnailSampleSize(4032, 3024))
    }

    @Test
    fun `small or empty images are decoded as they are`() {
        assertEquals(1, thumbnailSampleSize(600, 400))
        assertEquals(1, thumbnailSampleSize(0, 0))
        assertEquals(2, thumbnailSampleSize(1300, 10))
    }
}
