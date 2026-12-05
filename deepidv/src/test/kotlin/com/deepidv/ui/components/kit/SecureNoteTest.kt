package com.deepidv.ui.components.kit

import kotlin.test.Test
import kotlin.test.assertEquals

class SecureNoteTest {
    @Test
    fun `the lock is glued to the first word`() {
        val t = "Protégé par TripleLock® Encryption System"
        // U+FFFD is the inline-content placeholder; U+00A0 keeps it on the first word's line.
        assertEquals("\uFFFD\u00A0$t", secureNoteText(t).text)
    }
}
