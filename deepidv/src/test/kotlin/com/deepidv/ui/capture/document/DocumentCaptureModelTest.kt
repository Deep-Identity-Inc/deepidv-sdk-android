package com.deepidv.ui.capture.document

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraController
import com.deepidv.ui.capture.FakeCameraController
import com.deepidv.ui.capture.FakeCameraAuthorizer
import com.deepidv.ui.capture.emptyFrame
import com.deepidv.ui.capture.failingEncoder
import com.deepidv.ui.capture.framedDocument
import com.deepidv.ui.capture.image.StillEncoder
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import com.deepidv.ui.capture.stubEncoder
import com.deepidv.ui.capture.wholeFrameGuide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/**
 * Frames good enough to lock onto, long enough for the hold-still timer to run
 * out twice over.
 */
private fun steadyFrames(count: Int = 30) = List(count) { framedDocument() }

/**
 * The front, then the document leaving the guide, then the back.
 *
 * The gap in the middle is what arms the second capture: without a document
 * momentarily out of frame, the model waits out the flip grace period instead.
 */
private fun twoSidedFrames() = steadyFrames(30) + List(5) { emptyFrame } + steadyFrames(45)

/** Records what the model reported, and how many times it said anything at all. */
private class ResultRecorder {
    var result: Result<String>? = null
        private set
    var count: Int = 0
        private set

    val record: (Result<String>) -> Unit = { outcome ->
        result = outcome
        count++
    }

    fun error(): DeepIDVException {
        val thrown = assertNotNull(result, "nothing was reported").exceptionOrNull()
        return assertIs<DeepIDVException>(thrown)
    }
}

class DocumentCaptureModelTest {

    private fun TestScope.model(
        controller: CameraController,
        recorder: ResultRecorder,
        documentType: DocumentType = DocumentType.ID_CARD,
        captureMode: CaptureMode? = null,
        encoder: StillEncoder = stubEncoder,
        authorizer: CameraAuthorizer = AlwaysAuthorizedCamera,
        complete: suspend (FileInput, FileInput?, DocumentType) -> String = { _, _, _ -> "scanned" },
    ) = DocumentCaptureModel(
        documentType = documentType,
        captureMode = captureMode,
        controller = controller,
        evaluator = SyntheticDocumentEvaluator(),
        encoder = encoder,
        authorizer = authorizer,
        guide = wholeFrameGuide,
        timeSource = testScheduler.timeSource,
        scope = this,
        complete = complete,
        onResult = recorder.record,
    )

    @Test
    fun `a passport is captured from the front alone`() = runTest {
        val recorder = ResultRecorder()
        var backImage: FileInput? = null
        val model = model(
            controller = FakeCameraController.ofQualities(steadyFrames()),
            recorder = recorder,
            documentType = DocumentType.PASSPORT,
            complete = { _, back, _ -> backImage = back; "scanned" },
        )

        model.run()
        advanceUntilIdle()

        assertEquals("scanned", recorder.result?.getOrNull())
        assertNull(backImage)
    }

    @Test
    fun `a card is captured front then back without restarting the camera`() = runTest {
        val recorder = ResultRecorder()
        var backImage: FileInput? = null
        val controller = FakeCameraController.ofQualities(twoSidedFrames())
        val model = model(
            controller = controller,
            recorder = recorder,
            complete = { _, back, _ -> backImage = back; "scanned" },
        )

        model.run()
        advanceUntilIdle()

        assertEquals("scanned", recorder.result?.getOrNull())
        assertNotNull(backImage)
        assertEquals(1, controller.startCount)
    }

    @Test
    fun `an explicit front-only mode overrides a two-sided document`() = runTest {
        val recorder = ResultRecorder()
        var backImage: FileInput? = null
        val model = model(
            controller = FakeCameraController.ofQualities(steadyFrames()),
            recorder = recorder,
            documentType = DocumentType.DRIVERS_LICENSE,
            captureMode = CaptureMode.FRONT_ONLY,
            complete = { _, back, _ -> backImage = back; "scanned" },
        )

        model.run()
        advanceUntilIdle()

        assertEquals("scanned", recorder.result?.getOrNull())
        assertNull(backImage)
    }

    @Test
    fun `an explicit two-sided mode overrides a passport`() = runTest {
        val recorder = ResultRecorder()
        var backImage: FileInput? = null
        val model = model(
            controller = FakeCameraController.ofQualities(twoSidedFrames()),
            recorder = recorder,
            documentType = DocumentType.PASSPORT,
            captureMode = CaptureMode.FRONT_AND_BACK,
            complete = { _, back, _ -> backImage = back; "scanned" },
        )

        model.run()
        advanceUntilIdle()

        assertNotNull(backImage)
    }

    @Test
    fun `the manual shutter appears once auto-capture has had its chance`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofQualities(List(200) { emptyFrame }),
            recorder = recorder,
            documentType = DocumentType.PASSPORT,
        )

        model.run()
        advanceTimeBy(8_100.milliseconds)

        assertTrue(model.state.value.manualShutterVisible)
        assertNull(recorder.result)

        model.triggerManualCapture()
        advanceUntilIdle()

        assertEquals("scanned", recorder.result?.getOrNull())
    }

    @Test
    fun `a camera that stops before anything is captured is a failure`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofQualities(List(5) { emptyFrame }),
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
        assertEquals(
            "The camera stopped before a document could be captured.",
            recorder.error().message,
        )
    }

    @Test
    fun `an image that will not encode is a failure`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofQualities(steadyFrames()),
            recorder = recorder,
            documentType = DocumentType.PASSPORT,
            encoder = failingEncoder,
        )

        model.run()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
        assertEquals("Unable to process the captured image.", recorder.error().message)
    }

    @Test
    fun `an error from the scan itself passes through untouched`() = runTest {
        val recorder = ResultRecorder()
        val scanFailure = DeepIDVException.timeout("Request timed out after 30s")
        val model = model(
            controller = FakeCameraController.ofQualities(steadyFrames()),
            recorder = recorder,
            documentType = DocumentType.PASSPORT,
            complete = { _, _, _ -> throw scanFailure },
        )

        model.run()
        advanceUntilIdle()

        assertEquals(scanFailure, recorder.result?.exceptionOrNull())
    }

    @Test
    fun `refused camera access never opens the camera or calls the endpoint`() = runTest {
        val recorder = ResultRecorder()
        val controller = FakeCameraController.ofQualities(steadyFrames())
        var scanned = false
        val model = model(
            controller = controller,
            recorder = recorder,
            authorizer = FakeCameraAuthorizer(CameraAuthorizationStatus.DENIED),
            complete = { _, _, _ -> scanned = true; "scanned" },
        )

        model.run()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.error().kind)
        assertTrue(model.state.value.permissionDenied)
        assertFalse(controller.started)
        assertFalse(scanned)
    }

    @Test
    fun `a declined prompt is reported the same way as an outright refusal`() = runTest {
        val recorder = ResultRecorder()
        val authorizer = FakeCameraAuthorizer(
            CameraAuthorizationStatus.NOT_DETERMINED,
            grantOnRequest = false,
        )
        val model = model(
            controller = FakeCameraController.ofQualities(steadyFrames()),
            recorder = recorder,
            authorizer = authorizer,
        )

        model.run()
        advanceUntilIdle()

        assertEquals(1, authorizer.requestCount)
        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.error().kind)
    }

    @Test
    fun `cancelling ends the capture once and for good`() = runTest {
        val recorder = ResultRecorder()
        val controller = FakeCameraController.ofQualities(steadyFrames(200))
        val model = model(controller = controller, recorder = recorder)

        model.run()
        advanceTimeBy(500.milliseconds)
        model.cancel()
        model.cancel()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
        assertTrue(controller.stopped)
    }

    @Test
    fun `leaving the screen reports nothing at all`() = runTest {
        val recorder = ResultRecorder()
        val controller = FakeCameraController.ofQualities(steadyFrames(200))
        val model = model(controller = controller, recorder = recorder)

        model.run()
        advanceTimeBy(500.milliseconds)
        model.dispose()
        advanceUntilIdle()

        assertEquals(0, recorder.count)
        assertTrue(controller.stopped)
    }

    @Test
    fun `a one-sided document is asked for without mentioning sides`() = runTest {
        val model = model(
            controller = FakeCameraController.ofQualities(emptyList()),
            recorder = ResultRecorder(),
            documentType = DocumentType.PASSPORT,
        )

        assertEquals("Position your document in the frame", model.instructionText)
        assertNull(model.sideLabel)
    }

    @Test
    fun `a two-sided document names the side being captured`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofQualities(twoSidedFrames()),
            recorder = recorder,
        )

        assertEquals("Scan the front of your document", model.instructionText)
        assertEquals("Front of your ID", model.sideLabel)

        model.run()
        advanceTimeBy(3_500.milliseconds)

        assertEquals(DocumentCaptureModel.Phase.CAPTURING_BACK, model.state.value.phase)
        assertEquals("Flip your document and scan the back", model.instructionText)
        assertEquals("Back of your ID", model.sideLabel)
    }

    @Test
    fun `a manual press during the flip window is honoured, not held for the gate`() = runTest {
        val recorder = ResultRecorder()
        // The document never leaves the guide, so auto-capture of the back would
        // wait out the whole grace period; the person presses instead.
        val model = model(
            controller = FakeCameraController.ofQualities(steadyFrames(200)),
            recorder = recorder,
        )

        model.run()
        advanceTimeBy(3_500.milliseconds)
        assertEquals(DocumentCaptureModel.Phase.CAPTURING_BACK, model.state.value.phase)

        model.triggerManualCapture()
        // Long enough for the next frame plus the side-captured beat, but well
        // inside the grace period the gate would otherwise have waited out.
        advanceTimeBy(1_200.milliseconds)

        assertEquals(DocumentCaptureModel.Phase.PROCESSING, model.state.value.phase)
        advanceUntilIdle()
        assertEquals("scanned", recorder.result?.getOrNull())
    }

    @Test
    fun `a prompt that fails is treated as a refusal rather than escaping the loop`() = runTest {
        val recorder = ResultRecorder()
        val authorizer = object : CameraAuthorizer {
            override fun status() = CameraAuthorizationStatus.NOT_DETERMINED
            override suspend fun request(): Boolean = throw IllegalStateException("no activity")
        }
        val controller = FakeCameraController.ofQualities(steadyFrames())
        val model = model(controller = controller, recorder = recorder, authorizer = authorizer)

        model.run()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.error().kind)
        assertTrue(model.state.value.permissionDenied)
        assertFalse(controller.started)
    }

    @Test
    fun `the state says when the result is out`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofQualities(steadyFrames(200)),
            recorder = recorder,
        )

        model.run()
        advanceTimeBy(500.milliseconds)
        assertFalse(model.state.value.finished)

        model.cancel()
        assertTrue(model.state.value.finished)
    }
}
