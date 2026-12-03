package com.deepidv.ui.workflow

import androidx.annotation.StringRes
import com.deepidv.ApiErrorCode
import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVException.Kind
import com.deepidv.R
import com.deepidv.WorkflowFailure
import com.deepidv.WorkflowFailure.Code
import com.deepidv.WorkflowFailure.UserAction
import com.deepidv.WorkflowSessionFailure
import com.deepidv.WorkflowStepId
import com.deepidv.ui.localization.UiText

/** A title and a body line, both resources. */
internal data class FailureCopy(val title: UiText, val body: UiText)

private fun copy(@StringRes title: Int, @StringRes body: Int) =
    FailureCopy(UiText.Res(title), UiText.Res(body))

/**
 * Applicant-facing text for every failure and error the workflow screens show.
 *
 * Never reads [WorkflowFailure.message] or [DeepIDVException.message]: both are
 * developer strings. They carry whatever the server body said, and a 401's
 * message includes the redacted API key. The host still gets the untouched
 * values through `onResult`. Ported line for line from iOS `WorkflowFailureCopy`.
 */
internal object WorkflowFailureCopy {

    private val retryTitle = R.string.deepidv_lets_try_that_again
    private val errorTitle = R.string.deepidv_something_went_wrong

    /**
     * Copy for a failed step attempt. Checks the failure's code first, then its
     * suggested action, then falls back to a generic line. [step] picks between
     * the two readings of a liveness / ID mismatch, which can be reported on
     * either step.
     */
    fun failure(failure: WorkflowFailure?, step: WorkflowStepId): FailureCopy {
        if (failure == null) {
            return copy(retryTitle, R.string.deepidv_we_couldnt_complete_this_step_please_try_again)
        }
        when (failure.code) {
            Code.ID_FACE_NOT_DETECTED -> return copy(
                R.string.deepidv_we_couldnt_see_the_photo_on_your_id,
                R.string.deepidv_make_sure_the_photo_on_your_id_is_clearly_visible_then_try_again,
            )
            Code.ID_TEXT_NOT_READABLE -> return copy(
                R.string.deepidv_we_couldnt_read_your_id,
                R.string.deepidv_place_your_id_on_a_flat_surface_in_good_light_and_avoid_glare_then_try_again,
            )
            Code.DOCUMENT_TYPE_NOT_ACCEPTED -> return copy(
                R.string.deepidv_this_document_isnt_accepted,
                R.string.deepidv_please_use_a_different_type_of_id,
            )
            Code.DOCUMENT_TYPE_UNRECOGNIZED, Code.DOCUMENT_TYPE_LOW_CONFIDENCE -> return copy(
                R.string.deepidv_we_couldnt_recognize_your_id,
                R.string.deepidv_make_sure_youre_using_the_document_type_you_selected_capture_the_whole_document_in_good_light_then_try_again,
            )
            Code.SELFIE_FACE_NOT_DETECTED -> return copy(
                R.string.deepidv_we_couldnt_see_your_face,
                R.string.deepidv_look_straight_at_the_camera_in_good_light_then_take_your_selfie_again,
            )
            Code.SELFIE_MULTIPLE_FACES -> return copy(
                R.string.deepidv_more_than_one_face_in_your_selfie,
                R.string.deepidv_make_sure_only_you_are_in_the_frame_then_take_your_selfie_again,
            )
            Code.SELFIE_ID_FACE_MISMATCH -> return copy(
                R.string.deepidv_your_selfie_doesnt_match_your_id,
                R.string.deepidv_take_a_clear_selfie_of_yourself_the_person_on_the_id_and_try_again,
            )
            Code.LIVENESS_ID_MISMATCH -> return if (step == WorkflowStepId.ID_VERIFICATION) {
                copy(
                    R.string.deepidv_your_id_doesnt_match_your_face_check,
                    R.string.deepidv_please_use_your_own_id_and_try_again,
                )
            } else {
                copy(
                    R.string.deepidv_your_face_check_doesnt_match_your_id,
                    R.string.deepidv_please_make_sure_you_the_person_on_the_id_complete_the_face_check,
                )
            }
            Code.LIVENESS_FAILED -> return copy(
                R.string.deepidv_we_couldnt_verify_you,
                R.string.deepidv_follow_the_on_screen_prompts_in_good_light_then_try_again,
            )
            else -> Unit
        }

        return when (failure.userAction) {
            UserAction.RETAKE_DOCUMENT -> copy(retryTitle, R.string.deepidv_please_capture_your_id_again)
            UserAction.USE_DIFFERENT_DOCUMENT ->
                copy(retryTitle, R.string.deepidv_please_use_a_different_type_of_id)
            UserAction.RETAKE_SELFIE -> copy(retryTitle, R.string.deepidv_please_take_your_selfie_again)
            UserAction.RETRY_LIVENESS ->
                copy(retryTitle, R.string.deepidv_please_complete_the_face_check_again)
            UserAction.RETRY_STEP, UserAction.NONE ->
                copy(retryTitle, R.string.deepidv_we_couldnt_complete_this_step_please_try_again)
        }
    }

    /** Copy for a run that ended without reaching submission. */
    fun sessionFailure(failure: WorkflowSessionFailure): FailureCopy = when (failure.code) {
        WorkflowSessionFailure.Code.ATTEMPTS_EXHAUSTED -> copy(
            R.string.deepidv_we_couldnt_verify_your_identity,
            R.string.deepidv_youve_used_all_your_attempts,
        )
        WorkflowSessionFailure.Code.SESSION_EXPIRED -> copy(
            R.string.deepidv_this_verification_has_expired,
            R.string.deepidv_please_start_again,
        )
        else -> copy(
            R.string.deepidv_we_couldnt_verify_your_identity,
            R.string.deepidv_this_verification_cant_continue,
        )
    }

    /**
     * Copy for an SDK or API error. Checks the server's error code first, then
     * falls back to the error kind. Whether the screen offers "Try again" is the
     * model's decision, not made here.
     */
    fun error(error: DeepIDVException): FailureCopy {
        when (error.apiCode) {
            ApiErrorCode.SESSION_TERMINAL -> return copy(
                R.string.deepidv_verification_finished,
                R.string.deepidv_this_verification_is_already_finished,
            )
            ApiErrorCode.SESSION_ALREADY_STARTED -> return copy(
                R.string.deepidv_verification_in_progress,
                R.string.deepidv_this_verification_has_already_been_started,
            )
            ApiErrorCode.INVALID_MEDIA, ApiErrorCode.INVALID_UPLOAD_KEY ->
                return copy(errorTitle, R.string.deepidv_we_couldnt_use_that_photo_please_try_again)
            ApiErrorCode.LIVENESS_UPLOAD_INCOMPLETE,
            ApiErrorCode.LIVENESS_NOT_STARTED,
            ApiErrorCode.LIVENESS_RESULT_NOT_READY,
            -> return copy(errorTitle, R.string.deepidv_your_check_didnt_go_through_please_try_again)
            ApiErrorCode.INSUFFICIENT_FUNDS,
            ApiErrorCode.WORKFLOW_INACTIVE,
            ApiErrorCode.UNSUPPORTED_WORKFLOW_STEPS,
            -> return copy(
                errorTitle,
                R.string.deepidv_verification_isnt_available_right_now_please_contact_support,
            )
            else -> Unit
        }

        return when (error.kind) {
            Kind.NETWORK, Kind.TIMEOUT -> copy(
                R.string.deepidv_connection_problem,
                R.string.deepidv_we_couldnt_reach_the_server_check_your_connection_and_try_again,
            )
            Kind.RATE_LIMIT, Kind.SERVICE_UNAVAILABLE, Kind.API ->
                copy(errorTitle, R.string.deepidv_the_service_is_busy_right_now_please_try_again_in_a_moment)
            Kind.CAPTURE_FAILED ->
                copy(errorTitle, R.string.deepidv_we_couldnt_capture_your_photo_please_try_again)
            Kind.CAMERA_PERMISSION_DENIED -> copy(
                R.string.deepidv_camera_access_needed,
                R.string.deepidv_allow_camera_access_in_settings_to_continue,
            )
            Kind.AUTHENTICATION, Kind.AUTHORIZATION, Kind.INSUFFICIENT_FUNDS ->
                copy(errorTitle, R.string.deepidv_verification_isnt_set_up_correctly_please_contact_support)
            Kind.VALIDATION -> copy(errorTitle, R.string.deepidv_something_went_wrong_please_contact_support)
            Kind.NOT_FOUND ->
                copy(errorTitle, R.string.deepidv_we_couldnt_find_this_verification_please_contact_support)
            Kind.CONFLICT -> copy(errorTitle, R.string.deepidv_this_verification_cant_continue_from_here)
            Kind.CANCELLED, Kind.ANTI_CHEAT_BLOCKED ->
                copy(errorTitle, R.string.deepidv_something_went_wrong_please_try_again)
        }
    }
}
