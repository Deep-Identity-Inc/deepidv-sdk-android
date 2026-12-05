package com.deepidv.ui.components.kit

import com.deepidv.R
import com.deepidv.ui.localization.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StatusScreensTest {
    @Test
    fun `an error offers try again then close when retry is possible`() {
        val (p, s) = errorActions("Try again", "Close", onRetry = {}, onClose = {})
        assertEquals("Try again", p.title)
        assertEquals("Close", s?.title)
    }

    @Test
    fun `an error offers only close when retry cannot help`() {
        val (p, s) = errorActions("Try again", "Close", onRetry = null, onClose = {})
        assertEquals("Close", p.title)
        assertNull(s)
    }

    @Test
    fun `error actions run the callbacks they are named for`() {
        var retried = 0
        var closed = 0
        val (p, s) = errorActions("Try again", "Close", onRetry = { retried++ }, onClose = { closed++ })
        p.run()
        assertEquals(1 to 0, retried to closed)
        s?.run()
        assertEquals(1 to 1, retried to closed)
        val (only, _) = errorActions("Try again", "Close", onRetry = null, onClose = { closed++ })
        only.run()
        assertEquals(2, closed)
    }

    @Test
    fun `a passed liveness check is a success with no retry`() = assertEquals(
        LivenessResultCopy(
            StatusBadge.Success,
            UiText.Res(R.string.deepidv_liveness_confirmed),
            UiText.Res(R.string.deepidv_thanks_thats_everything_we_need),
            offersRetry = false,
        ),
        livenessResultCopy(true),
    )

    @Test
    fun `a failed liveness check defaults to the iOS retry copy`() = assertEquals(
        LivenessResultCopy(
            StatusBadge.Retry,
            UiText.Res(R.string.deepidv_we_couldnt_verify_you),
            UiText.Res(R.string.deepidv_make_sure_your_face_is_well_lit_and_fills_the_oval_then_try_again),
            offersRetry = true,
        ),
        livenessResultCopy(false),
    )

    @Test
    fun `failure copy overrides the default`() {
        val t = UiText.Res(R.string.deepidv_close)
        assertEquals(t, livenessResultCopy(false, retryTitle = t).title)
        assertEquals(t, livenessResultCopy(false, retryMessage = t).message)
    }

    @Test
    fun `failure copy does not leak into a passed check`() {
        val t = UiText.Res(R.string.deepidv_close)
        assertEquals(livenessResultCopy(true), livenessResultCopy(true, retryTitle = t, retryMessage = t))
    }

    @Test
    fun `the attempts note counts down with the plural`() =
        assertEquals(UiText.Plural(R.plurals.deepidv_attempts_left, 2, listOf(2)), attemptsLeftNote(2))
}
