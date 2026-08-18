package com.deepidv.ui.liveness.amplify

import com.amplifyframework.predictions.PredictionsException
import com.amplifyframework.ui.liveness.model.FaceLivenessDetectionException
import com.deepidv.DeepIDVException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FaceLivenessErrorMapperTest {

    private val underlying = IllegalStateException("stream closed")

    @Test
    fun `a refused camera maps to the permission kind`() {
        val mapped = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException.CameraPermissionDeniedException(),
        )

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, mapped.kind)
    }

    @Test
    fun `closing the detector maps to a cancellation, not a failure`() {
        val mapped = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException.UserCancelledException(),
        )

        assertEquals(DeepIDVException.Kind.CANCELLED, mapped.kind)
    }

    @Test
    fun `a device that cannot produce video maps to a capture failure`() {
        val encoding = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException.VideoEncodingException(throwable = underlying),
        )
        val muxing = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException.VideoMuxingException(throwable = underlying),
        )

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, encoding.kind)
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, muxing.kind)
        assertEquals(underlying, encoding.cause)
    }

    @Test
    fun `rejected credentials map to the authorization kind`() {
        val mapped = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException.AccessDeniedException(throwable = underlying),
        )

        assertEquals(DeepIDVException.Kind.AUTHORIZATION, mapped.kind)
    }

    @Test
    fun `a request the service could not act on maps to a validation error`() {
        val missing = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException.SessionNotFoundException(throwable = underlying),
        )
        val unsupported = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException.UnsupportedChallengeTypeException(throwable = underlying),
        )

        assertEquals(DeepIDVException.Kind.VALIDATION, missing.kind)
        assertEquals(DeepIDVException.Kind.VALIDATION, unsupported.kind)
        assertEquals(underlying, missing.cause)
        // A local validation failure never has an HTTP status behind it.
        assertNull(missing.status)
    }

    @Test
    fun `a session timeout maps to the provider kind`() {
        val mapped = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException.SessionTimedOutException(throwable = underlying),
        )

        assertEquals(DeepIDVException.Kind.FACE_LIVENESS_PROVIDER_ERROR, mapped.kind)
        assertEquals(underlying, mapped.cause)
    }

    @Test
    fun `anything the detector does not name lands on the provider kind`() {
        // A dropped socket, an internal error, whatever the artifact adds next:
        // the base type with nothing typed underneath it.
        val mapped = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException(
                message = "Stream closed.",
                throwable = underlying,
            ),
        )

        assertEquals(DeepIDVException.Kind.FACE_LIVENESS_PROVIDER_ERROR, mapped.kind)
        assertEquals("face_liveness_provider_error", mapped.code)
        assertEquals(underlying, mapped.cause)
        assertNull(mapped.status)
    }

    /**
     * How the detector actually delivers a service-side error: the base type,
     * whose `throwable` is the predictions layer's exception, whose cause is the
     * typed error the service sent.
     */
    private fun serviceError(message: String, wire: Throwable) = FaceLivenessDetectionException(
        message = message,
        throwable = PredictionsException(message, wire, "See attached exception for more details."),
    )

    /**
     * The service's typed errors are `internal` to the predictions artifact, so
     * a test can only build one the way the runtime does — by name.
     */
    private fun wire(simpleName: String, message: String): Throwable =
        Class.forName("com.amplifyframework.predictions.aws.models.liveness.$simpleName")
            .getConstructor(String::class.java)
            .newInstance(message) as Throwable

    @Test
    fun `a throttled stream maps to the rate limit kind, not the provider kind`() {
        val mapped = FaceLivenessErrorMapper.map(
            serviceError("Failed since the user made too many requests.", wire("ThrottlingException", "Rate exceeded")),
        )

        assertEquals(DeepIDVException.Kind.RATE_LIMIT, mapped.kind)
        assertEquals("Failed since the user made too many requests.", mapped.message)
    }

    @Test
    fun `an outage or an exhausted quota maps to service unavailable`() {
        val outage = FaceLivenessErrorMapper.map(
            serviceError("Service is currently unavailable.", wire("ServiceUnavailableException", "down")),
        )
        val quota = FaceLivenessErrorMapper.map(
            serviceError("Too many requests.", wire("ServiceQuotaExceededException", "quota")),
        )

        assertEquals(DeepIDVException.Kind.SERVICE_UNAVAILABLE, outage.kind)
        assertEquals(DeepIDVException.Kind.SERVICE_UNAVAILABLE, quota.kind)
    }

    @Test
    fun `a rejected signature or unknown client maps to the authorization kind`() {
        val signature = FaceLivenessErrorMapper.map(
            serviceError("Invalid signature", wire("InvalidSignatureException", "bad sig")),
        )
        val client = FaceLivenessErrorMapper.map(
            serviceError("Unrecognized client", wire("UnrecognizedClientException", "who?")),
        )

        assertEquals(DeepIDVException.Kind.AUTHORIZATION, signature.kind)
        assertEquals(DeepIDVException.Kind.AUTHORIZATION, client.kind)
    }

    @Test
    fun `a request the service rejected maps to a validation error`() {
        val mapped = FaceLivenessErrorMapper.map(
            serviceError("An error occurred during the face liveness flow.", wire("ValidationException", "bad input")),
        )

        assertEquals(DeepIDVException.Kind.VALIDATION, mapped.kind)
    }

    @Test
    fun `a service error buried one layer deeper is still found`() {
        // Should the artifact ever add another wrapper, the chain is walked, not indexed.
        val mapped = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException(
                message = "Rate exceeded.",
                throwable = RuntimeException(
                    "wrapped",
                    PredictionsException("inner", wire("ThrottlingException", "Rate exceeded"), "retry"),
                ),
            ),
        )

        assertEquals(DeepIDVException.Kind.RATE_LIMIT, mapped.kind)
    }

    @Test
    fun `an internal server error stays on the provider kind`() {
        val mapped = FaceLivenessErrorMapper.map(
            serviceError("An error occurred during the face liveness flow.", wire("InternalServerException", "oops")),
        )

        assertEquals(DeepIDVException.Kind.FACE_LIVENESS_PROVIDER_ERROR, mapped.kind)
    }

    @Test
    fun `the detector's own wording is what a host reads`() {
        val cases = listOf(
            FaceLivenessDetectionException.CameraPermissionDeniedException(),
            FaceLivenessDetectionException.UserCancelledException(),
            FaceLivenessDetectionException.AccessDeniedException(),
            FaceLivenessDetectionException.SessionNotFoundException(),
            FaceLivenessDetectionException.SessionTimedOutException(),
            FaceLivenessDetectionException.UnsupportedChallengeTypeException(),
            FaceLivenessDetectionException.VideoEncodingException(),
            FaceLivenessDetectionException.VideoMuxingException(),
            FaceLivenessDetectionException("Something else entirely."),
        )

        cases.forEach { error ->
            assertEquals(error.message, FaceLivenessErrorMapper.map(error).message)
        }
    }
}
