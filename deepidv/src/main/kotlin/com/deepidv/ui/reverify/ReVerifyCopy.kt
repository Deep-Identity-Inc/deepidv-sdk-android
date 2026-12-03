package com.deepidv.ui.reverify

import androidx.annotation.StringRes
import com.deepidv.ApiErrorCode
import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVException.Kind
import com.deepidv.R
import com.deepidv.ui.localization.UiText

/**
 * Applicant-facing text for the re-verify screen's failed phase, the only
 * on-screen error the screen has.
 *
 * Never reads [DeepIDVException.message]: outside the re-verification codes it
 * is whatever the server body carried (`"ServerError"`, `"InvalidBody"`, a
 * sandbox message), and a 401's includes the redacted API key. The host still
 * gets the untouched error through `onResult`. Ported from iOS `ReVerifyCopy`.
 */
internal object ReVerifyCopy {

    private const val LIVENESS_NOT_STARTED = "liveness_not_started"

    private fun res(@StringRes id: Int) = UiText.Res(id)

    /**
     * Checks the code first, then falls back to the kind. The code is the
     * server's [DeepIDVException.apiCode], or a raw [DeepIDVException.code] of
     * `liveness_not_started` (iOS reads only the latter). Whether the screen
     * offers "Try again" is the model's decision, not made here.
     */
    fun message(error: DeepIDVException): UiText {
        if (error.apiCode == ApiErrorCode.LIVENESS_NOT_STARTED || error.code == LIVENESS_NOT_STARTED) {
            return res(R.string.deepidv_your_check_didnt_go_through_please_try_again)
        }
        return when (error.kind) {
            Kind.NETWORK, Kind.TIMEOUT ->
                res(R.string.deepidv_we_couldnt_reach_the_server_check_your_connection_and_try_again)
            Kind.RATE_LIMIT, Kind.SERVICE_UNAVAILABLE, Kind.API ->
                res(R.string.deepidv_the_service_is_busy_right_now_please_try_again_in_a_moment)
            Kind.CAPTURE_FAILED -> res(R.string.deepidv_we_couldnt_capture_your_face_please_try_again)
            Kind.CAMERA_PERMISSION_DENIED -> res(R.string.deepidv_allow_camera_access_in_settings_to_continue)
            Kind.AUTHENTICATION ->
                res(R.string.deepidv_re_verification_isnt_set_up_correctly_please_contact_support)
            Kind.VALIDATION -> res(R.string.deepidv_something_went_wrong_please_contact_support)
            else -> res(R.string.deepidv_something_went_wrong_please_try_again)
        }
    }
}
