package com.deepidv.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

class AnnouncementStateTest {
    @Test
    fun `announcing the same text twice is two announcements`() {
        val s = AnnouncementState()
        s.announce("Front captured")
        s.announce("Front captured")
        assertEquals(2, s.generation)
        assertEquals("Front captured", s.pending)
    }
}
