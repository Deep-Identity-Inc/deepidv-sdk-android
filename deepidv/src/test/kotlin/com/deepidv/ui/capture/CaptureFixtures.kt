package com.deepidv.ui.capture

import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.DocumentCaptureAnalyzer
import com.deepidv.ui.capture.document.Offset
import com.deepidv.ui.capture.image.DocumentStillEncoding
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

/**
 * An open passport booklet, as the detector measures it around the photo page:
 * in position, but under the blur bar.
 */
internal fun page() = CaptureQuality(
    documentDetected = true,
    fillRatio = 0.76,
    aspectRatio = DocumentCaptureAnalyzer.OPEN_BOOKLET,
    sharpness = 50.0,
    glareRatio = 0.0,
)

/** A reading that clears every selfie gate. */
internal fun framedFace() = FaceQuality(faceCount = 1, faceWidthRatio = 0.4, centerOffset = 0.05)

/** A reading with nobody in frame. */
internal val noFace = FaceQuality(faceCount = 0)

/** An encoder that succeeds without touching an image codec. */
internal val stubEncoder = StillEncoder { FileInput.Bytes(byteArrayOf(1, 2, 3)) }

/** An encoder that always fails, for the "unable to process" paths. */
internal val failingEncoder = StillEncoder { throw IllegalStateException("codec unavailable") }

/** A document encoder that succeeds without touching an image codec: JPEG magic bytes. */
internal val stubDocumentEncoder = DocumentStillEncoding { _, _ ->
    FileInput.Bytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
}

/** A document encoder that always fails with a typed capture error. */
internal val failingDocumentEncoder = DocumentStillEncoding { _, _ -> throw DeepIDVException.captureFailed("boom") }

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
