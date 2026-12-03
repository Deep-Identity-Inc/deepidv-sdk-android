package com.deepidv.ui.igaming

import com.deepidv.DeepIDVException
import com.deepidv.R
import com.deepidv.ui.components.icons.DeepIDVIcons
import com.deepidv.ui.components.kit.StatusBadge
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.workflow.WorkflowFailureCopy

/** A status-screen button: its label, and which intent it runs. */
internal enum class AntiCheatAction(val title: UiText) {
    /** Opens this app's system settings, where the camera can be allowed. */
    OPEN_SETTINGS(UiText.Res(R.string.deepidv_open_settings)),

    /** `retry()`: a fresh capture, which reports again. */
    TRY_AGAIN(UiText.Res(R.string.deepidv_try_again)),
}

/** What the anti-cheat screen draws (iOS `AntiCheatFlowView.content`). */
internal sealed interface AntiCheatScreen {
    /** The selfie capture. */
    data object Capture : AntiCheatScreen

    /** Nothing: `CANCELLED` was reported and the host removes the screen. */
    data object Blank : AntiCheatScreen

    /** A wait, verdict or failure screen. */
    data class Status(
        val badge: StatusBadge,
        val title: UiText,
        val body: UiText? = null,
        val primary: AntiCheatAction? = null,
        val secondary: AntiCheatAction? = null,
    ) : AntiCheatScreen
}

/**
 * The screen for [state]. Failure text comes only from [WorkflowFailureCopy],
 * never from the exception.
 */
internal fun antiCheatScreen(state: AntiCheatModel.State): AntiCheatScreen = when (state) {
    AntiCheatModel.State.Idle, AntiCheatModel.State.Capturing -> AntiCheatScreen.Capture

    AntiCheatModel.State.Checking -> AntiCheatScreen.Status(
        badge = StatusBadge.Working(DeepIDVIcons.AccountBox),
        title = UiText.Res(R.string.deepidv_checking_your_photo),
        body = UiText.Res(R.string.deepidv_this_only_takes_a_moment),
    )

    is AntiCheatModel.State.Finished -> if (state.result.isDuplicate) {
        AntiCheatScreen.Status(StatusBadge.Warning, UiText.Res(R.string.deepidv_this_face_is_already_registered))
    } else {
        AntiCheatScreen.Status(StatusBadge.Success, UiText.Res(R.string.deepidv_check_complete))
    }

    is AntiCheatModel.State.Failed -> failure(state.error)

    AntiCheatModel.State.Cancelled -> AntiCheatScreen.Blank
}

private fun failure(error: DeepIDVException): AntiCheatScreen.Status {
    val copy = WorkflowFailureCopy.error(error)
    return if (error.kind == DeepIDVException.Kind.CAMERA_PERMISSION_DENIED) {
        // Try again re-arms a capture that is refused at once: Settings comes first.
        AntiCheatScreen.Status(
            badge = StatusBadge.Camera,
            title = UiText.Res(R.string.deepidv_camera_access_is_off),
            body = copy.body,
            primary = AntiCheatAction.OPEN_SETTINGS,
            secondary = AntiCheatAction.TRY_AGAIN,
        )
    } else {
        AntiCheatScreen.Status(
            badge = StatusBadge.Warning,
            title = copy.title,
            body = copy.body,
            primary = AntiCheatAction.TRY_AGAIN,
        )
    }
}

/**
 * The selfie surface's failure as the model takes it. The surface reports only
 * [DeepIDVException]s; anything else is wrapped as an unexpected network
 * failure, as the model wraps an unexpected check failure.
 */
internal fun selfieFailure(error: Throwable): DeepIDVException =
    error as? DeepIDVException ?: DeepIDVException.network("Selfie capture failed unexpectedly.", error)
