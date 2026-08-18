package com.deepidv.ui.liveness.amplify

import com.amplifyframework.ui.liveness.model.FaceLivenessDetectionException
import com.deepidv.DeepIDVException

/**
 * Turns what the detector raises into what a host catches.
 *
 * Two things about the detector's exception type shape this mapping. It is not a
 * `Throwable` — it is a plain class carrying a message, a recovery suggestion,
 * and the underlying AWS error nested as `throwable` — so the nested error is
 * what becomes the cause wherever the SDK's own error kind has room for one.
 * And its subclasses are fewer than the failure modes: the detector has already
 * folded every AWS-side error that is not one of four named cases into the base
 * type before we see it.
 *
 * That leaves throttling and service outages with no distinct shape to match on.
 * They arrive as the base type and land on the catch-all rather than on
 * `RATE_LIMIT` or `SERVICE_UNAVAILABLE`, which is honest: at that point the SDK
 * genuinely cannot tell them apart from any other streaming failure, and
 * guessing would put a retryable-looking kind on something that is not.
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

        // Session timeouts, the face never matching the oval, a closed socket,
        // and anything the artifact adds later. All of it is the provider
        // failing on its own terms.
        else -> DeepIDVException.faceLivenessProviderError(error.message, error.throwable)
    }
}
