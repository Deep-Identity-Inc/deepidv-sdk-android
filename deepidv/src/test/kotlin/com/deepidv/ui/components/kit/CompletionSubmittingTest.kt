package com.deepidv.ui.components.kit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class CompletionSubmittingTest {
    @Test fun `the completion screen closes itself after three seconds`() = assertEquals(3.seconds, CompletionAutoClose)

    @Test fun `done fires once even when tapped as the timer ends`() {
        var calls = 0
        val done = OnceAction { calls++ }
        done()
        done()
        assertEquals(1, calls)
    }

    @Test fun `the light sweeps down and back over the ID every 2_4 seconds`() {
        assertEquals(0f, submittingSweepOffset(0.0, 100f), 0.001f)
        assertEquals(55f, submittingSweepOffset(0.6, 100f), 0.001f)
        assertEquals(-55f, submittingSweepOffset(1.8, 100f), 0.001f)
    }

    @Test fun `the ID photo keeps the card aspect`() = assertEquals(189.16f, SubmittingPhotoHeight.value, 0.01f)
}
