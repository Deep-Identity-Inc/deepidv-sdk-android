package com.deepidv.ui.liveness.amplify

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
        // Everything the detector cannot classify — throttling, an outage, a
        // dropped socket, whatever it adds next — arrives as the base type.
        val mapped = FaceLivenessErrorMapper.map(
            FaceLivenessDetectionException(
                message = "Rate exceeded.",
                throwable = underlying,
            ),
        )

        assertEquals(DeepIDVException.Kind.FACE_LIVENESS_PROVIDER_ERROR, mapped.kind)
        assertEquals("face_liveness_provider_error", mapped.code)
        assertEquals(underlying, mapped.cause)
        assertNull(mapped.status)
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
