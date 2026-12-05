package com.deepidv.ui.liveness.clip

import kotlin.test.Test
import kotlin.test.assertEquals

class ClipClockTest {

    @Test
    fun `the clip starts at zero`() {
        assertEquals(0L, ClipClock().next(5_000_000_000))
    }

    @Test
    fun `steady frames keep their real spacing`() {
        val clock = ClipClock()
        assertEquals(listOf(0L, 33_000L, 66_000L), listOf(0L, 33_000_000L, 66_000_000L).map(clock::next))
    }

    @Test
    fun `a stall collapses to a tenth of a second`() {
        val clock = ClipClock()
        clock.next(0)
        clock.next(33_000_000)
        assertEquals(133_000L, clock.next(2_033_000_000))
    }

    @Test
    fun `a repeated or backwards timestamp still moves forward`() {
        val clock = ClipClock()
        clock.next(1_000_000_000)
        assertEquals(1_667L, clock.next(1_000_000_000))
        assertEquals(3_334L, clock.next(900_000_000))
    }

    @Test
    fun `the clip constants match iOS`() {
        assertEquals(100_000L, ClipClock.MAX_GAP_US)
        assertEquals(1_667L, ClipClock.MIN_TICK_US)
    }
}
