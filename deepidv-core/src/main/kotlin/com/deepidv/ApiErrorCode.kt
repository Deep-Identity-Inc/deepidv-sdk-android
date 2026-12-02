package com.deepidv

/**
 * The server's machine-readable reason for refusing a request, read from the
 * top-level `code` of an error body.
 *
 * An open set: compare against the constants on the companion, and expect values
 * this SDK version does not know. Any string the server sends is preserved in
 * [value].
 */
@JvmInline
value class ApiErrorCode(val value: String) {

    companion object {
        val VALIDATION_ERROR = ApiErrorCode("VALIDATION_ERROR")
        val WORKFLOW_INACTIVE = ApiErrorCode("WORKFLOW_INACTIVE")
        val UNSUPPORTED_WORKFLOW_STEPS = ApiErrorCode("UNSUPPORTED_WORKFLOW_STEPS")
        val INVALID_UPLOAD_KEY = ApiErrorCode("INVALID_UPLOAD_KEY")
        val INVALID_MEDIA = ApiErrorCode("INVALID_MEDIA")
        val UPLOAD_SLOT_NOT_REQUIRED = ApiErrorCode("UPLOAD_SLOT_NOT_REQUIRED")
        val INSUFFICIENT_FUNDS = ApiErrorCode("INSUFFICIENT_FUNDS")
        val FORBIDDEN = ApiErrorCode("FORBIDDEN")
        val ORGANIZATION_NOT_FOUND = ApiErrorCode("ORGANIZATION_NOT_FOUND")
        val WORKFLOW_NOT_FOUND = ApiErrorCode("WORKFLOW_NOT_FOUND")
        val SESSION_NOT_FOUND = ApiErrorCode("SESSION_NOT_FOUND")
        val EXECUTION_STATE_NOT_FOUND = ApiErrorCode("EXECUTION_STATE_NOT_FOUND")
        val STEP_NOT_FOUND = ApiErrorCode("STEP_NOT_FOUND")
        val SESSION_TERMINAL = ApiErrorCode("SESSION_TERMINAL")
        val SESSION_ALREADY_STARTED = ApiErrorCode("SESSION_ALREADY_STARTED")
        val NO_ACTIVE_STEP = ApiErrorCode("NO_ACTIVE_STEP")
        val STEP_OUT_OF_ORDER = ApiErrorCode("STEP_OUT_OF_ORDER")
        val STEP_NOT_SUBMITTABLE = ApiErrorCode("STEP_NOT_SUBMITTABLE")
        val STEP_CONFLICT = ApiErrorCode("STEP_CONFLICT")
        val LIVENESS_NOT_STARTED = ApiErrorCode("LIVENESS_NOT_STARTED")
        val LIVENESS_RESULT_NOT_READY = ApiErrorCode("LIVENESS_RESULT_NOT_READY")
        val LIVENESS_UPLOAD_INCOMPLETE = ApiErrorCode("LIVENESS_UPLOAD_INCOMPLETE")
        val STEP_NOT_RUNNABLE = ApiErrorCode("STEP_NOT_RUNNABLE")
        val INTERNAL_ERROR = ApiErrorCode("INTERNAL_ERROR")

        /** A server code iOS 1.3.1 has no constant for. */
        val ID_CAPTURE_NOT_ENABLED = ApiErrorCode("ID_CAPTURE_NOT_ENABLED")
        /** A server code iOS 1.3.1 has no constant for. */
        val ID_CAPTURE_RATE_LIMITED = ApiErrorCode("ID_CAPTURE_RATE_LIMITED")
        /** A server code iOS 1.3.1 has no constant for. */
        val ID_CAPTURE_CLASSIFIER_UNAVAILABLE = ApiErrorCode("ID_CAPTURE_CLASSIFIER_UNAVAILABLE")
        /** A server code iOS 1.3.1 has no constant for. */
        val STEP_NOT_READY = ApiErrorCode("STEP_NOT_READY")
        /** A server code iOS 1.3.1 has no constant for. */
        val NAMES_REQUIRED_NO_ID_STEP = ApiErrorCode("NAMES_REQUIRED_NO_ID_STEP")
        /** A server code iOS 1.3.1 has no constant for. */
        val NAMES_REQUIRED_FOR_STEP = ApiErrorCode("NAMES_REQUIRED_FOR_STEP")
        /** A server code iOS 1.3.1 has no constant for. */
        val PHONE_REQUIRED = ApiErrorCode("PHONE_REQUIRED")
        /** A server code iOS 1.3.1 has no constant for. */
        val PHONE_VERIFICATION_UNAVAILABLE = ApiErrorCode("PHONE_VERIFICATION_UNAVAILABLE")
        /** A server code iOS 1.3.1 has no constant for. */
        val STEP_NOT_CONFIGURED = ApiErrorCode("STEP_NOT_CONFIGURED")
    }
}
