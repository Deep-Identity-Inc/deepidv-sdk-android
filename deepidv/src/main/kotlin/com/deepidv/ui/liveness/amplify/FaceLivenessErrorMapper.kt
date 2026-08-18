package com.deepidv.ui.liveness.amplify

import com.amplifyframework.ui.liveness.model.FaceLivenessDetectionException
import com.deepidv.DeepIDVException

/**
 * Turns what the detector raises into what a host catches.
 *
 * Two things about the detector's exception type shape this mapping. It is not a
 * `Throwable` — it is a plain class carrying a message, a recovery suggestion,
 * and the underlying error nested as `throwable` — so the nested error is what
 * becomes the cause wherever the SDK's own error kind has room for one. And its
 * subclasses are fewer than the failure modes: the detector names permission,
 * cancellation, video, access-denied and session errors, and folds everything the
 * streaming service reports into the base type.
 *
 * That base type is not opaque, though. Its `throwable` is the predictions
 * layer's exception, and *that* one's cause is the typed error the service
 * actually sent — a throttle, a quota, an outage, a bad signature. Reading one
 * level further down is what lets throttling reach `RATE_LIMIT` and an outage
 * reach `SERVICE_UNAVAILABLE`, the same way the HTTP client reports them, instead
 * of both disappearing into the provider catch-all. Only errors with a typed
 * shape are read this way; nothing is inferred from message text.
 *
 * Those wire types are `internal` to the predictions artifact — public on the
 * bytecode, invisible to Kotlin — so they are matched by fully-qualified class
 * name rather than by `is`. It is still a match on the type, just spelled out.
 *
 * The message is always the detector's own. It knows what went wrong more
 * precisely than anything this could substitute for it.
 */
internal object FaceLivenessErrorMapper {

    fun map(error: FaceLivenessDetectionException): DeepIDVException = when (error) {
        is FaceLivenessDetectionException.CameraPermissionDeniedException ->
            DeepIDVException.cameraPermissionDenied(error.message)

        is FaceLivenessDetectionException.UserCancelledException ->
            DeepIDVException.cancelled(error.message)

        // The device could not produce usable video at all, which is the same
        // dead end the capture screens report when the camera gives them nothing.
        is FaceLivenessDetectionException.VideoEncodingException,
        is FaceLivenessDetectionException.VideoMuxingException,
        -> DeepIDVException.captureFailed(error.message, error.throwable)

        is FaceLivenessDetectionException.AccessDeniedException ->
            DeepIDVException.authorization(error.message)

        // Both mean the request was wrong before the stream ever got going: an
        // id the service does not know, or a challenge the artifact cannot run.
        is FaceLivenessDetectionException.SessionNotFoundException,
        is FaceLivenessDetectionException.UnsupportedChallengeTypeException,
        -> DeepIDVException.validation(error.message, cause = error.throwable)

        else -> mapServiceError(error) ?: DeepIDVException.faceLivenessProviderError(
            error.message,
            error.throwable,
        )
    }

    /**
     * The typed service error behind a base-type failure, if there is one.
     *
     * The service's own exception sits somewhere in the cause chain under the
     * detector's `throwable`; the chain is walked rather than indexed so a
     * future extra layer of wrapping does not silently turn a throttle back into
     * a provider error.
     */
    private fun mapServiceError(error: FaceLivenessDetectionException): DeepIDVException? {
        var current: Throwable? = error.throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            when (current::class.java.name) {
                THROTTLING ->
                    return DeepIDVException.rateLimit(error.message)

                SERVICE_QUOTA_EXCEEDED,
                SERVICE_UNAVAILABLE,
                -> return DeepIDVException.serviceUnavailable(error.message)

                INVALID_SIGNATURE,
                UNRECOGNIZED_CLIENT,
                -> return DeepIDVException.authorization(error.message)

                VALIDATION ->
                    return DeepIDVException.validation(error.message, cause = error.throwable)
            }
            current = current.cause
            depth++
        }
        // Session timeouts, the face never matching the oval, a closed socket,
        // an internal server error, and anything the artifact adds later: the
        // provider failing on its own terms.
        return null
    }

    /** Cause chains are short; this only guards against a cycle. */
    private const val MAX_CAUSE_DEPTH = 8

    // The typed errors the streaming service sends, as the predictions artifact
    // names them (`com.amplifyframework.predictions.aws.models.liveness.*`).
    private const val WIRE = "com.amplifyframework.predictions.aws.models.liveness."
    private const val THROTTLING = WIRE + "ThrottlingException"
    private const val SERVICE_QUOTA_EXCEEDED = WIRE + "ServiceQuotaExceededException"
    private const val SERVICE_UNAVAILABLE = WIRE + "ServiceUnavailableException"
    private const val INVALID_SIGNATURE = WIRE + "InvalidSignatureException"
    private const val UNRECOGNIZED_CLIENT = WIRE + "UnrecognizedClientException"
    private const val VALIDATION = WIRE + "ValidationException"
}
