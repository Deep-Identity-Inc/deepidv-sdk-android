package com.deepidv

import kotlin.test.Test
import kotlin.test.assertEquals

class FileInputNormalizeTest {

    @Test
    fun `normalize no longer caps the size`() {
        val bytes = ByteArray(16 * 1024 * 1024) { 1 }

        assertEquals(16 * 1024 * 1024, FileInput.Bytes(bytes).normalize().size)
    }
}
