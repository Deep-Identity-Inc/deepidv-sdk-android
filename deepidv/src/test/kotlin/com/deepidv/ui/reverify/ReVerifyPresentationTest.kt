package com.deepidv.ui.reverify

import com.deepidv.CustomLivenessSession
import com.deepidv.DeepIDVException
import com.deepidv.R
import com.deepidv.ReVerifyResult
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.localization.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReVerifyPresentationTest {

    private val liveness = ReVerifyPhase.Liveness(
        CustomLivenessSession("lv-1", reVerifyScript),
        attemptsRemaining = null,
        guidance = ReVerifyGuidance.INITIAL,
    )
    private val failed = ReVerifyPhase.Failed(DeepIDVException.network("offline"))
    private val outcome = ReVerifyPhase.Outcome(
        Result.success(ReVerifyResult.Verified("rv-1", "sess-original", "user-1")),
    )

    @Test
    fun `progress screens follow the phase`() {
        val table: List<Pair<ReVerifyPhase, ReVerifyProgress?>> = listOf(
            ReVerifyPhase.Checking to ReVerifyProgress(
                title = UiText.Res(R.string.deepidv_getting_ready),
                body = UiText.Res(R.string.deepidv_next_a_quick_check_that_its_really_you),
                icon = DeepIDVIcons.Face,
                closes = true,
            ),
            ReVerifyPhase.Uploading to ReVerifyProgress(
                title = UiText.Res(R.string.deepidv_sending_your_check),
                body = UiText.Res(R.string.deepidv_this_only_takes_a_moment),
                icon = DeepIDVIcons.ArrowUpward,
                closes = false,
            ),
            ReVerifyPhase.Deciding to ReVerifyProgress(
                title = UiText.Res(R.string.deepidv_checking_its_you),
                body = UiText.Res(R.string.deepidv_this_can_take_a_few_seconds),
                icon = DeepIDVIcons.VerifiedUser,
                closes = false,
            ),
            liveness to null,
            failed to null,
            outcome to null,
        )
        table.forEach { (phase, expected) -> assertEquals(expected, reVerifyProgress(phase), "$phase") }
    }

    @Test
    fun `the banner shows guidance and the count only when there is one`() {
        assertNull(reVerifyBanner(ReVerifyGuidance.INITIAL, attemptsRemaining = null))
        assertEquals(
            ReVerifyBanner(guidance = null, attempts = UiText.Plural(R.plurals.deepidv_attempts_remaining, 2)),
            reVerifyBanner(ReVerifyGuidance.INITIAL, attemptsRemaining = 2),
        )
        assertEquals(
            ReVerifyBanner(
                guidance = UiText.Res(
                    R.string.deepidv_we_couldnt_match_your_face_try_again_in_good_lighting_facing_the_camera,
                ),
                attempts = UiText.Plural(R.plurals.deepidv_attempts_remaining, 1),
            ),
            reVerifyBanner(ReVerifyGuidance.RETRY_MISMATCH, attemptsRemaining = 1),
        )
        assertEquals(
            ReVerifyBanner(
                guidance = UiText.Res(R.string.deepidv_the_liveness_check_didnt_pass_hold_still_and_follow_the_prompts),
                attempts = null,
            ),
            reVerifyBanner(ReVerifyGuidance.RETRY_LIVENESS, attemptsRemaining = null),
        )
    }

    @Test
    fun `a retryable failure offers try again and close, otherwise close only`() {
        val error = DeepIDVException.api("ServerError", status = 500)
        assertEquals(
            ReVerifyFailureScreen(
                title = UiText.Res(R.string.deepidv_that_didnt_work),
                body = ReVerifyCopy.message(error),
                primary = ReVerifyFailureAction.TRY_AGAIN,
                secondary = ReVerifyFailureAction.CLOSE,
                closes = false,
            ),
            reVerifyFailure(error, canRetry = true),
        )
        assertEquals(
            ReVerifyFailureScreen(
                title = UiText.Res(R.string.deepidv_we_couldnt_continue),
                body = ReVerifyCopy.message(error),
                primary = ReVerifyFailureAction.CLOSE,
                secondary = null,
                closes = false,
            ),
            reVerifyFailure(error, canRetry = false),
        )
        assertEquals(UiText.Res(R.string.deepidv_try_again), ReVerifyFailureAction.TRY_AGAIN.title)
        assertEquals(UiText.Res(R.string.deepidv_close), ReVerifyFailureAction.CLOSE.title)
    }

    @Test
    fun `back cancels while running, dismisses on the failure screen and belongs to the host after the outcome`() {
        val table: List<Pair<ReVerifyPhase, ReVerifyBack>> = listOf(
            ReVerifyPhase.Checking to ReVerifyBack.CANCEL,
            liveness to ReVerifyBack.CANCEL,
            ReVerifyPhase.Uploading to ReVerifyBack.CANCEL,
            ReVerifyPhase.Deciding to ReVerifyBack.CANCEL,
            failed to ReVerifyBack.DISMISS_FAILURE,
            outcome to ReVerifyBack.HOST,
        )
        table.forEach { (phase, expected) -> assertEquals(expected, reVerifyBack(phase), "$phase") }
    }

    // Android-only: a declined camera permission reads DENIED, so Try again alone
    // would loop to this screen. Settings comes first (as anti-cheat), Try again
    // second, and Close moves to the corner button.
    @Test
    fun `a camera-denied failure offers open settings first and keeps close`() {
        val error = DeepIDVException.cameraPermissionDenied("Camera access is required for re-verification.")
        assertEquals(
            ReVerifyFailureScreen(
                title = UiText.Res(R.string.deepidv_that_didnt_work),
                body = ReVerifyCopy.message(error),
                primary = ReVerifyFailureAction.OPEN_SETTINGS,
                secondary = ReVerifyFailureAction.TRY_AGAIN,
                closes = true,
            ),
            reVerifyFailure(error, canRetry = true),
        )
        assertEquals(
            ReVerifyFailureScreen(
                title = UiText.Res(R.string.deepidv_we_couldnt_continue),
                body = ReVerifyCopy.message(error),
                primary = ReVerifyFailureAction.OPEN_SETTINGS,
                secondary = ReVerifyFailureAction.CLOSE,
                closes = false,
            ),
            reVerifyFailure(error, canRetry = false),
        )
        assertEquals(UiText.Res(R.string.deepidv_open_settings), ReVerifyFailureAction.OPEN_SETTINGS.title)
    }
}
