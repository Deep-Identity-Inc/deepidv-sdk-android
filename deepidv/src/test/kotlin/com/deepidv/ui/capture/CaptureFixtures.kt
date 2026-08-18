package com.deepidv.ui.capture

import com.deepidv.FileInput
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.GuideRect
import com.deepidv.ui.capture.document.Offset
import com.deepidv.ui.capture.image.StillEncoder
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import com.deepidv.ui.capture.selfie.FaceQuality

/**
 * The canned readings and collaborators the capture model tests share.
 *
 * Every capture test is really a question about the state machine, so the values
 * that feed it are kept in one place and named for what they mean rather than
 * respelled per test as a wall of numbers.
 */

/** A reading that clears every document gate. */
internal fun framedDocument(center: Offset? = Offset(0.5, 0.5)) = CaptureQuality(
    documentDetected = true,
    fillRatio = 0.7,
    aspectRatio = 1.586,
    sharpness = 400.0,
    glareRatio = 0.0,
    center = center,
)

/** A reading with nothing in frame. */
internal val emptyFrame = CaptureQuality(documentDetected = false)

/** A reading that clears every selfie gate. */
internal fun framedFace() = FaceQuality(faceCount = 1, faceWidthRatio = 0.4, centerOffset = 0.05)

/** A reading with nobody in frame. */
internal val noFace = FaceQuality(faceCount = 0)

/** The whole frame, for tests where the guide geometry is not what is under test. */
internal val wholeFrameGuide = GuideRect(0f, 0f, 1f, 1f)

/** An encoder that succeeds without touching an image codec. */
internal val stubEncoder = StillEncoder { FileInput.Bytes(byteArrayOf(1, 2, 3)) }

/** An encoder that always fails, for the "unable to process" paths. */
internal val failingEncoder = StillEncoder { throw IllegalStateException("codec unavailable") }

/** An authorizer whose answers are fixed up front. */
internal class FakeCameraAuthorizer(
    private val status: CameraAuthorizationStatus,
    private val grantOnRequest: Boolean = true,
) : CameraAuthorizer {

    /** How many times the prompt was raised. */
    var requestCount: Int = 0
        private set

    override fun status(): CameraAuthorizationStatus = status

    override suspend fun request(): Boolean {
        requestCount++
        return grantOnRequest
    }
}
