package com.deepidv.ui.capture.selfie

import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraController
import com.deepidv.ui.capture.FakeCameraAuthorizer
import com.deepidv.ui.capture.FakeCameraController
import com.deepidv.ui.capture.failingEncoder
import com.deepidv.ui.capture.framedFace
import com.deepidv.ui.capture.image.StillEncoder
import com.deepidv.ui.capture.noFace
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import com.deepidv.ui.capture.stubEncoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private class ResultRecorder {
    var result: Result<FileInput>? = null
        private set
    var count: Int = 0
        private set

    val record: (Result<FileInput>) -> Unit = { outcome ->
        result = outcome
        count++
    }

    fun error(): DeepIDVException {
        val thrown = assertNotNull(result, "nothing was reported").exceptionOrNull()
        return assertIs<DeepIDVException>(thrown)
    }
}

class SelfieCaptureModelTest {

    private fun TestScope.model(
        controller: CameraController,
        recorder: ResultRecorder,
        encoder: StillEncoder = stubEncoder,
        authorizer: CameraAuthorizer = AlwaysAuthorizedCamera,
        // No freeze by default, as in the iOS suite: the photo is reported as soon as it is encoded.
        tunables: SelfieCaptureTunables = SelfieCaptureTunables(capturedDisplay = Duration.ZERO),
    ) = SelfieCaptureModel(
        controller = controller,
        evaluator = SyntheticFaceEvaluator(),
        encoder = encoder,
        authorizer = authorizer,
        tunables = tunables,
        timeSource = testScheduler.timeSource,
        scope = this,
        onResult = recorder.record,
    )

    // iOS: aWellFramedFaceAutoCapturesAndReturnsAFileInput
    @Test
    fun `a steady face is captured on its own`() = runTest {
        val recorder = ResultRecorder()
        val controller = FakeCameraController.ofFaces(List(30) { framedFace() })
        val model = model(controller = controller, recorder = recorder)

        model.run()
        advanceUntilIdle()

        assertIs<FileInput.Bytes>(recorder.result?.getOrNull())
        assertTrue(controller.stopped)
    }

    // iOS: autoCaptureHoldsOffDuringTheWarmupPeriod
    @Test
    fun `the warm-up holds auto-capture back even on a good frame`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofFaces(List(60) { framedFace() }),
            recorder = recorder,
        )

        model.run()
        // Well past the six good frames the streak needs, well short of the warm-up.
        advanceTimeBy(1_000.milliseconds)

        assertNull(recorder.result)
        assertEquals(SelfieGuidance.HOLD_STEADY, model.state.value.guidance)
    }

    // iOS: manualCaptureIsNotDelayedByTheWarmupPeriod
    @Test
    fun `an explicit press is not held back by the warm-up`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofFaces(List(60) { noFace }),
            recorder = recorder,
        )

        model.run()
        advanceTimeBy(300.milliseconds)
        model.triggerManualCapture()
        advanceTimeBy(300.milliseconds)

        assertNotNull(recorder.result?.getOrNull())
    }

    @Test
    fun `the manual shutter appears once auto-capture has had its chance`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofFaces(List(200) { noFace }),
            recorder = recorder,
        )

        model.run()
        advanceTimeBy(8_100.milliseconds)

        assertTrue(model.state.value.manualShutterVisible)
        assertNull(recorder.result)

        model.triggerManualCapture()
        advanceUntilIdle()

        assertNotNull(recorder.result?.getOrNull())
    }

    // iOS: noFramingLockBeforeStreamEndsFailsAsCaptureFailed
    @Test
    fun `a camera that stops before anything is captured is a failure`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofFaces(List(5) { noFace }),
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
        assertEquals(
            "The camera stopped before a selfie could be captured.",
            recorder.error().message,
        )
    }

    // iOS: aFailedSelfieEncodeSurfacesCaptureFailed
    @Test
    fun `a selfie that will not encode is a failure`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofFaces(List(40) { framedFace() }),
            recorder = recorder,
            encoder = failingEncoder,
        )

        model.run()
        advanceUntilIdle()

        assertEquals("Unable to process the selfie.", recorder.error().message)
    }

    // iOS: deniedCameraPermissionSurfacesTypedError
    @Test
    fun `refused camera access never opens the camera`() = runTest {
        val recorder = ResultRecorder()
        val controller = FakeCameraController.ofFaces(List(40) { framedFace() })
        val model = model(
            controller = controller,
            recorder = recorder,
            authorizer = FakeCameraAuthorizer(CameraAuthorizationStatus.DENIED),
        )

        model.run()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.error().kind)
        assertEquals("Camera access is required to take a selfie.", recorder.error().message)
        assertTrue(model.state.value.permissionDenied)
        assertTrue(!controller.started)
    }

    // iOS: cancelSurfacesCancelled
    @Test
    fun `cancelling ends the capture once and for good`() = runTest {
        val recorder = ResultRecorder()
        val controller = FakeCameraController.ofFaces(List(200) { framedFace() })
        val model = model(controller = controller, recorder = recorder)

        model.run()
        advanceTimeBy(300.milliseconds)
        model.cancel()
        model.cancel()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
        assertTrue(controller.stopped)
        assertTrue(model.state.value.finished)
    }

    @Test
    fun `a prompt that fails is treated as a refusal rather than escaping the loop`() = runTest {
        val recorder = ResultRecorder()
        val authorizer = object : CameraAuthorizer {
            override fun status() = CameraAuthorizationStatus.NOT_DETERMINED
            override suspend fun request(): Boolean = throw IllegalStateException("no activity")
        }
        val controller = FakeCameraController.ofFaces(List(30) { framedFace() })
        val model = model(controller = controller, recorder = recorder, authorizer = authorizer)

        model.run()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.error().kind)
        assertTrue(model.state.value.permissionDenied)
        assertTrue(model.state.value.finished)
        assertTrue(!controller.started)
    }

    // iOS: manualShutterCapturesWhenFramingNeverLocks
    @Test
    fun `a press captures even when framing never locks`() = runTest {
        val recorder = ResultRecorder()
        // Never a usable face, so only the press can capture.
        val model = model(
            controller = FakeCameraController.ofFaces(List(6) { noFace }),
            recorder = recorder,
        )

        model.triggerManualCapture()
        model.run()
        advanceUntilIdle()

        assertIs<FileInput.Bytes>(recorder.result?.getOrNull())
    }

    @Test
    fun `the photo is held in the oval before it is reported`() = runTest {
        val recorder = ResultRecorder()
        val controller = FakeCameraController.ofFaces(List(200) { noFace })
        var decoded: FileInput? = null
        val model = SelfieCaptureModel(
            controller = controller,
            evaluator = SyntheticFaceEvaluator(),
            encoder = stubEncoder,
            tunables = SelfieCaptureTunables(capturedDisplay = 900.milliseconds),
            timeSource = testScheduler.timeSource,
            scope = this,
            previewDecoder = { image -> decoded = image; null },
            onResult = recorder.record,
        )

        model.run()
        // Past the timeout, so the manual shutter is showing when the press lands.
        advanceTimeBy(8_100.milliseconds)
        assertTrue(model.state.value.manualShutterVisible)
        model.triggerManualCapture()
        advanceTimeBy(200.milliseconds)

        val frozen = model.state.value
        assertTrue(frozen.captured)
        assertNull(frozen.guidance)
        assertFalse(frozen.manualShutterVisible)
        assertFalse(frozen.finished)
        assertIs<FileInput.Bytes>(decoded)
        assertEquals(0, recorder.count)

        advanceTimeBy(900.milliseconds)

        assertEquals(1, recorder.count)
        assertIs<FileInput.Bytes>(recorder.result?.getOrNull())
        assertTrue(model.state.value.finished)
    }

    @Test
    fun `cancelling during the freeze reports cancelled, not the photo`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofFaces(List(200) { noFace }),
            recorder = recorder,
            tunables = SelfieCaptureTunables(capturedDisplay = 900.milliseconds),
        )

        model.triggerManualCapture()
        model.run()
        advanceTimeBy(200.milliseconds)
        assertTrue(model.state.value.captured)

        model.cancel()
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `no freeze when the display time is zero`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            controller = FakeCameraController.ofFaces(List(200) { noFace }),
            recorder = recorder,
        )

        model.triggerManualCapture()
        model.run()
        // One frame in: the photo is out at once, never frozen.
        advanceTimeBy(200.milliseconds)

        assertEquals(1, recorder.count)
        assertIs<FileInput.Bytes>(recorder.result?.getOrNull())
        assertFalse(model.state.value.captured)
        assertNull(model.state.value.capturedImage)
    }

    @Test
    fun `leaving during the freeze reports nothing`() = runTest {
        val recorder = ResultRecorder()
        val controller = FakeCameraController.ofFaces(List(200) { noFace })
        val model = model(
            controller = controller,
            recorder = recorder,
            tunables = SelfieCaptureTunables(capturedDisplay = 900.milliseconds),
        )

        model.triggerManualCapture()
        model.run()
        advanceTimeBy(200.milliseconds)
        assertTrue(model.state.value.captured)

        model.dispose()
        advanceUntilIdle()

        assertEquals(0, recorder.count)
        assertTrue(controller.stopped)
    }

    @Test
    fun `a photo that cannot be previewed still freezes and is still reported`() = runTest {
        val recorder = ResultRecorder()
        val model = SelfieCaptureModel(
            controller = FakeCameraController.ofFaces(List(200) { noFace }),
            evaluator = SyntheticFaceEvaluator(),
            encoder = stubEncoder,
            tunables = SelfieCaptureTunables(capturedDisplay = 900.milliseconds),
            timeSource = testScheduler.timeSource,
            scope = this,
            previewDecoder = { throw IllegalArgumentException("not an image") },
            onResult = recorder.record,
        )

        model.triggerManualCapture()
        model.run()
        advanceTimeBy(200.milliseconds)

        assertTrue(model.state.value.captured)
        assertNull(model.state.value.capturedImage)
        assertEquals(0, recorder.count)

        advanceTimeBy(900.milliseconds)

        assertEquals(1, recorder.count)
        assertIs<FileInput.Bytes>(recorder.result?.getOrNull())
    }
}
