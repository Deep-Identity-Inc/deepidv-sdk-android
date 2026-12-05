package com.deepidv.ui.reverify

import androidx.compose.ui.graphics.vector.ImageVector
import com.deepidv.DeepIDVException
import com.deepidv.R
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.localization.UiText

/**
 * A progress screen (iOS `progressView`): the working badge's [icon], the
 * words, and whether it has a close button ([closes]).
 */
internal data class ReVerifyProgress(
    val title: UiText,
    val body: UiText,
    val icon: ImageVector,
    val closes: Boolean,
)

/** The progress screen for [phase], or `null` when [phase] draws something else. */
internal fun reVerifyProgress(phase: ReVerifyPhase): ReVerifyProgress? = when (phase) {
    ReVerifyPhase.Checking -> ReVerifyProgress(
        title = UiText.Res(R.string.deepidv_getting_ready),
        body = UiText.Res(R.string.deepidv_next_a_quick_check_that_its_really_you),
        icon = DeepIDVIcons.Face,
        closes = true,
    )
    ReVerifyPhase.Uploading -> ReVerifyProgress(
        title = UiText.Res(R.string.deepidv_sending_your_check),
        body = UiText.Res(R.string.deepidv_this_only_takes_a_moment),
        icon = DeepIDVIcons.ArrowUpward,
        closes = false,
    )
    ReVerifyPhase.Deciding -> ReVerifyProgress(
        title = UiText.Res(R.string.deepidv_checking_its_you),
        body = UiText.Res(R.string.deepidv_this_can_take_a_few_seconds),
        icon = DeepIDVIcons.VerifiedUser,
        closes = false,
    )
    is ReVerifyPhase.Liveness, is ReVerifyPhase.Failed, is ReVerifyPhase.Outcome -> null
}

/**
 * The banner over the capture (iOS `attemptBanner`): why the last attempt
 * didn't count ([guidance]) and how many are left ([attempts]). At least one is
 * set.
 */
internal data class ReVerifyBanner(val guidance: UiText?, val attempts: UiText?)

/** The banner for an attempt, or `null` on a first attempt with no count. */
internal fun reVerifyBanner(guidance: ReVerifyGuidance, attemptsRemaining: Int?): ReVerifyBanner? {
    val text = when (guidance) {
        ReVerifyGuidance.INITIAL -> null
        ReVerifyGuidance.RETRY_MISMATCH ->
            UiText.Res(R.string.deepidv_we_couldnt_match_your_face_try_again_in_good_lighting_facing_the_camera)
        ReVerifyGuidance.RETRY_LIVENESS ->
            UiText.Res(R.string.deepidv_the_liveness_check_didnt_pass_hold_still_and_follow_the_prompts)
    }
    val attempts = attemptsRemaining?.let { UiText.Plural(R.plurals.deepidv_attempts_remaining, it) }
    if (text == null && attempts == null) return null
    return ReVerifyBanner(text, attempts)
}

/** A failure-screen button: its label, and which model intent it runs. */
internal enum class ReVerifyFailureAction(val title: UiText) {
    /** `retry()`. */
    TRY_AGAIN(UiText.Res(R.string.deepidv_try_again)),

    /** `dismissFailure()`: reports the original error. */
    CLOSE(UiText.Res(R.string.deepidv_close)),

    /**
     * Opens this app's system settings, where the camera can be allowed.
     * Android-only: iOS offers Try again and Close.
     */
    OPEN_SETTINGS(UiText.Res(R.string.deepidv_open_settings)),
}

/**
 * The failure screen (iOS `failureView`). [closes] adds the corner close button,
 * which runs Close, when Close isn't one of the two buttons.
 */
internal data class ReVerifyFailureScreen(
    val title: UiText,
    val body: UiText,
    val primary: ReVerifyFailureAction,
    val secondary: ReVerifyFailureAction?,
    val closes: Boolean = false,
)

/**
 * The failure screen for [error]. Its text comes only from [ReVerifyCopy],
 * never from the exception; whether it offers "Try again" is the model's
 * [ReVerifyFlowModel.canRetry].
 */
internal fun reVerifyFailure(error: DeepIDVException, canRetry: Boolean): ReVerifyFailureScreen =
    if (error.kind == DeepIDVException.Kind.CAMERA_PERMISSION_DENIED) {
        // Android-only: a declined permission reads DENIED, so Try again alone
        // loops back here. Settings comes first (as anti-cheat); Close stays.
        ReVerifyFailureScreen(
            title = UiText.Res(if (canRetry) R.string.deepidv_that_didnt_work else R.string.deepidv_we_couldnt_continue),
            body = ReVerifyCopy.message(error),
            primary = ReVerifyFailureAction.OPEN_SETTINGS,
            secondary = if (canRetry) ReVerifyFailureAction.TRY_AGAIN else ReVerifyFailureAction.CLOSE,
            closes = canRetry,
        )
    } else if (canRetry) {
        ReVerifyFailureScreen(
            title = UiText.Res(R.string.deepidv_that_didnt_work),
            body = ReVerifyCopy.message(error),
            primary = ReVerifyFailureAction.TRY_AGAIN,
            secondary = ReVerifyFailureAction.CLOSE,
        )
    } else {
        ReVerifyFailureScreen(
            title = UiText.Res(R.string.deepidv_we_couldnt_continue),
            body = ReVerifyCopy.message(error),
            primary = ReVerifyFailureAction.CLOSE,
            secondary = null,
        )
    }

/** What system back does on the re-verify screen. */
internal enum class ReVerifyBack {
    /** Ends the run with `CANCELLED` (iOS close button). */
    CANCEL,

    /** The failure screen's Close: reports the original error. */
    DISMISS_FAILURE,

    /** The run is over and the screen is blank: back is the host's. */
    HOST,
}

/** Back = the screen's exit while it runs; nothing once the outcome is out. */
internal fun reVerifyBack(phase: ReVerifyPhase): ReVerifyBack = when (phase) {
    ReVerifyPhase.Checking, is ReVerifyPhase.Liveness, ReVerifyPhase.Uploading, ReVerifyPhase.Deciding ->
        ReVerifyBack.CANCEL
    is ReVerifyPhase.Failed -> ReVerifyBack.DISMISS_FAILURE
    is ReVerifyPhase.Outcome -> ReVerifyBack.HOST
}
