package com.deepidv.ui.reverify

import com.deepidv.ApiErrorCode
import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVException.Kind
import com.deepidv.R
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.workflow.english
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val RESTART_LIMIT = "Your check didn't go through. Please try again."
private const val CONNECTION = "We couldn't reach the server. Check your connection and try again."
private const val BUSY = "The service is busy right now. Please try again in a moment."
private const val CAPTURE = "We couldn't capture your face. Please try again."
private const val CAMERA = "Allow camera access in Settings to continue."
private const val SETUP = "Re-verification isn't set up correctly. Please contact support."
private const val CONTACT_SUPPORT = "Something went wrong. Please contact support."
private const val FALLBACK = "Something went wrong. Please try again."

private fun text(error: DeepIDVException) = english(ReVerifyCopy.message(error))

/** One exception per kind; the `when` has no `else`, so a new kind breaks the build here. */
private fun exceptionFor(kind: Kind): DeepIDVException = when (kind) {
    Kind.VALIDATION -> DeepIDVException.validation("x")
    Kind.AUTHENTICATION -> DeepIDVException.authentication("x", apiKey = "sk_live_abcd")
    Kind.INSUFFICIENT_FUNDS -> DeepIDVException.insufficientFunds("x")
    Kind.AUTHORIZATION -> DeepIDVException.authorization("x")
    Kind.NOT_FOUND -> DeepIDVException.notFound("x")
    Kind.CONFLICT -> DeepIDVException.conflict("x")
    Kind.RATE_LIMIT -> DeepIDVException.rateLimit("x")
    Kind.SERVICE_UNAVAILABLE -> DeepIDVException.serviceUnavailable("x")
    Kind.API -> DeepIDVException.api("x", status = 502)
    Kind.NETWORK -> DeepIDVException.network("x")
    Kind.TIMEOUT -> DeepIDVException.timeout("x")
    Kind.CAMERA_PERMISSION_DENIED -> DeepIDVException.cameraPermissionDenied("x")
    Kind.CANCELLED -> DeepIDVException.cancelled("x")
    Kind.CAPTURE_FAILED -> DeepIDVException.captureFailed("x")
    Kind.ANTI_CHEAT_BLOCKED -> DeepIDVException.antiCheatBlocked("x")
}

class ReVerifyCopyTest {

    @Test
    fun `liveness not started uses the restart limit row`() {
        val error = DeepIDVException.conflict(
            "No liveness check is in progress.",
            apiCode = ApiErrorCode.LIVENESS_NOT_STARTED,
        )
        assertEquals(UiText.Res(R.string.deepidv_your_check_didnt_go_through_please_try_again), ReVerifyCopy.message(error))
        assertEquals(RESTART_LIMIT, text(error))
    }

    /** A bare `code` of `liveness_not_started` (iOS's only code field) also selects the row. */
    @Test
    fun `liveness not started by raw code uses the restart limit row`() {
        val error = DeepIDVException.api("x", status = 409, code = "liveness_not_started")
        assertEquals(RESTART_LIMIT, text(error))
    }

    /** The code is checked before the kind: the same code on a kind with its own row still wins. */
    @Test
    fun `code wins over kind`() {
        val error = DeepIDVException.rateLimit("x", apiCode = ApiErrorCode.LIVENESS_NOT_STARTED)
        assertEquals(RESTART_LIMIT, text(error))
    }

    @Test
    fun `server error body is not shown`() {
        val error = DeepIDVException.api("ServerError", status = 500)
        val text = text(error)
        assertEquals(BUSY, text)
        assertFalse(text.contains("ServerError"))
    }

    @Test
    fun `invalid body is not shown`() {
        val error = DeepIDVException.validation("InvalidBody")
        val text = text(error)
        assertEquals(CONTACT_SUPPORT, text)
        assertFalse(text.contains("InvalidBody"))
    }

    @Test
    fun `redacted API key is not shown`() {
        val error = DeepIDVException.authentication("Unauthorized (api key: sk_...abcd)", apiKey = "sk_live_abcd")
        val text = text(error)
        assertEquals(SETUP, text)
        assertFalse(text.contains("sk_"))
    }

    @Test
    fun `every kind has a row`() {
        for (kind in Kind.entries) {
            val (id, line) = when (kind) {
                Kind.NETWORK, Kind.TIMEOUT ->
                    R.string.deepidv_we_couldnt_reach_the_server_check_your_connection_and_try_again to CONNECTION
                Kind.RATE_LIMIT, Kind.SERVICE_UNAVAILABLE, Kind.API ->
                    R.string.deepidv_the_service_is_busy_right_now_please_try_again_in_a_moment to BUSY
                Kind.CAPTURE_FAILED -> R.string.deepidv_we_couldnt_capture_your_face_please_try_again to CAPTURE
                Kind.CAMERA_PERMISSION_DENIED ->
                    R.string.deepidv_allow_camera_access_in_settings_to_continue to CAMERA
                Kind.AUTHENTICATION ->
                    R.string.deepidv_re_verification_isnt_set_up_correctly_please_contact_support to SETUP
                Kind.VALIDATION -> R.string.deepidv_something_went_wrong_please_contact_support to CONTACT_SUPPORT
                Kind.INSUFFICIENT_FUNDS, Kind.AUTHORIZATION, Kind.NOT_FOUND, Kind.CONFLICT,
                Kind.CANCELLED, Kind.ANTI_CHEAT_BLOCKED,
                -> R.string.deepidv_something_went_wrong_please_try_again to FALLBACK
            }
            val message = ReVerifyCopy.message(exceptionFor(kind))
            assertEquals(UiText.Res(id), message, "$kind")
            assertEquals(line, english(message), "$kind")
        }
    }
}
