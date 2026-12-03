package com.deepidv.ui.capture.document

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.R
import com.deepidv.ui.capture.CameraController
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.FakeCameraAuthorizer
import com.deepidv.ui.capture.FakeCameraController
import com.deepidv.ui.capture.failingDocumentEncoder
import com.deepidv.ui.capture.image.DocumentStillEncoding
import com.deepidv.ui.capture.document.classifier.ClassifierVerdict
import com.deepidv.ui.capture.document.classifier.DocumentClassifying
import com.deepidv.ui.capture.document.classifier.FakeClassifier
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import com.deepidv.ui.capture.stubDocumentEncoder
import com.deepidv.ui.localization.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

// The capture model is driven entirely through its seams, so the whole flow —
// auto-capture, front/back sequencing, manual fallback, permission, cancel,
// upload — runs on the JVM with a scripted camera and a virtual clock.
// iOS `DocumentCaptureModelTests.swift`, one test per iOS test, plus the
// Android-only lifecycle checks at the end.

/** iOS `good()`: in position, sharp and free of glare. */
private fun good() = CaptureQuality(documentDetected = true, fillRatio = 0.72, aspectRatio = 1.586, sharpness = 300.0, glareRatio = 0.0)

/** iOS `searching()`: nothing in view. */
private fun searching() = CaptureQuality(documentDetected = false)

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

    val isSuccess: Boolean get() = result?.isSuccess == true

    fun error(): DeepIDVException {
        val thrown = assertNotNull(result, "nothing was reported").exceptionOrNull()
        return assertIs<DeepIDVException>(thrown)
    }
}

/** iOS `ScanSpy`: the `complete` operation, recording every call. */
private class ScanSpy {
    class Call(val front: FileInput, val back: FileInput?, val type: DocumentType)

    val calls = mutableListOf<Call>()
    var error: Throwable? = null

    val scan: suspend (FileInput, FileInput?, DocumentType) -> String = { front, back, type ->
        calls += Call(front, back, type)
        error?.let { throw it }
        "scanned"
    }
}

class DocumentCaptureModelTest {

    /**
     * iOS `makeModel`: hold-still 0 so the dwell completes on the analyzer's first
     * capture decision, and no confirmation beats, so the tests are frame-driven.
     */
    private fun TestScope.model(
        type: DocumentType,
        captureMode: CaptureMode? = null,
        controller: CameraController,
        encoder: DocumentStillEncoding = stubDocumentEncoder,
        authorizer: CameraAuthorizer = AlwaysAuthorizedCamera,
        scanSpy: ScanSpy = ScanSpy(),
        recorder: ResultRecorder,
        classifier: DocumentClassifying? = null,
        scope: CoroutineScope = this,
    ) = DocumentCaptureModel(
        documentType = type,
        captureMode = captureMode,
        controller = controller,
        evaluator = SyntheticDocumentEvaluator(),
        encoder = encoder,
        authorizer = authorizer,
        tunables = DocumentCaptureTunables(
            stabilityFrameCount = 4,
            holdStillDuration = Duration.ZERO,
            sideCapturedDisplay = Duration.ZERO,
            doneDisplay = Duration.ZERO,
        ),
        classifier = classifier,
        timeSource = testScheduler.timeSource,
        clock = { testScheduler.currentTime / 1000.0 },
        scope = scope,
        complete = scanSpy.scan,
        onResult = recorder.record,
    )

    private fun qualities(vararg runs: List<CaptureQuality>) = FakeCameraController.ofQualities(runs.toList().flatten())

    // MARK: - Happy paths

    @Test
    fun `passport scan uploads front only and succeeds`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        val model = model(
            type = DocumentType.PASSPORT,
            controller = qualities(List(4) { good() }),
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertEquals(1, scanSpy.calls.size)
        assertEquals(DocumentType.PASSPORT, scanSpy.calls.first().type)
        assertNull(scanSpy.calls.first().back, "front only")
        assertTrue(recorder.isSuccess)
    }

    @Test
    fun `card scan captures front then back and succeeds`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        // Four steady frames lock the front; a no-document frame (the flip) arms
        // the back; four more steady frames lock the back — all in one stream pass.
        val controller = qualities(List(4) { good() }, listOf(searching()), List(4) { good() })
        val model = model(type = DocumentType.ID_CARD, controller = controller, scanSpy = scanSpy, recorder = recorder)

        model.run()
        advanceUntilIdle()

        assertEquals(1, scanSpy.calls.size)
        assertEquals(DocumentType.ID_CARD, scanSpy.calls.first().type)
        assertNotNull(scanSpy.calls.first().back, "the back is captured for a two-sided document")
        assertTrue(recorder.isSuccess)
        assertEquals(1, controller.startCount, "one camera session covers both sides")
    }

    @Test
    fun `capture mode override can make card front only`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        val model = model(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(List(4) { good() }),
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertEquals(1, scanSpy.calls.size)
        assertNull(scanSpy.calls.first().back)
        assertTrue(recorder.isSuccess)
    }

    @Test
    fun `capture mode override can require passport back`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        val model = model(
            type = DocumentType.PASSPORT,
            captureMode = CaptureMode.FRONT_AND_BACK,
            controller = qualities(List(4) { good() }, listOf(searching()), List(4) { good() }),
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertEquals(1, scanSpy.calls.size)
        assertNotNull(scanSpy.calls.first().back)
        assertTrue(recorder.isSuccess)
    }

    @Test
    fun `manual shutter captures when auto never locks`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        // Frames never pass the gates, so only a manual tap can capture.
        val model = model(
            type = DocumentType.PASSPORT,
            controller = qualities(List(6) { searching() }),
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.triggerManualCapture()
        model.run()
        advanceUntilIdle()

        assertEquals(1, scanSpy.calls.size)
        assertTrue(recorder.isSuccess)
    }

    // MARK: - Failure & control paths

    @Test
    fun `no lock before the stream ends fails as capture failed`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        val model = model(
            type = DocumentType.PASSPORT,
            controller = qualities(List(6) { searching() }),
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertTrue(scanSpy.calls.isEmpty())
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
        assertEquals("The camera stopped before a document could be captured.", recorder.error().message)
    }

    @Test
    fun `a failed encode surfaces capture failed`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        val model = model(
            type = DocumentType.PASSPORT,
            controller = qualities(List(4) { good() }),
            encoder = failingDocumentEncoder,
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertTrue(scanSpy.calls.isEmpty())
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
    }

    @Test
    fun `a scan error propagates unchanged`() = runTest {
        val scanSpy = ScanSpy().apply { error = DeepIDVException.rateLimit("slow down") }
        val recorder = ResultRecorder()
        val model = model(
            type = DocumentType.PASSPORT,
            controller = qualities(List(4) { good() }),
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertEquals(1, scanSpy.calls.size, "the scan was attempted")
        assertEquals(DeepIDVException.Kind.RATE_LIMIT, recorder.error().kind, "and its error surfaced as-is")
    }

    @Test
    fun `denied camera permission surfaces typed error without scanning`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        val controller = qualities(List(4) { good() })
        val model = model(
            type = DocumentType.PASSPORT,
            controller = controller,
            authorizer = FakeCameraAuthorizer(CameraAuthorizationStatus.DENIED),
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertTrue(scanSpy.calls.isEmpty())
        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.error().kind)
        assertTrue(model.state.value.permissionDenied, "drives the in-screen Settings prompt")
        assertFalse(controller.started)
    }

    @Test
    fun `declined first run prompt surfaces permission denied`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        val authorizer = FakeCameraAuthorizer(CameraAuthorizationStatus.NOT_DETERMINED, grantOnRequest = false)
        val model = model(
            type = DocumentType.PASSPORT,
            controller = qualities(List(4) { good() }),
            authorizer = authorizer,
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertTrue(scanSpy.calls.isEmpty())
        assertEquals(1, authorizer.requestCount)
        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.error().kind)
    }

    @Test
    fun `cancel surfaces cancelled and is terminal`() = runTest {
        val scanSpy = ScanSpy()
        val recorder = ResultRecorder()
        val model = model(
            type = DocumentType.PASSPORT,
            controller = qualities(List(4) { good() }),
            scanSpy = scanSpy,
            recorder = recorder,
        )

        model.cancel()
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)

        // A later run does nothing: the result is reported exactly once.
        model.run()
        advanceUntilIdle()
        assertTrue(scanSpy.calls.isEmpty())
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
        assertEquals(1, recorder.count)
    }

    // MARK: - Presentation

    @Test
    fun `instruction text reflects type and side`() = runTest {
        val card = model(
            type = DocumentType.ID_CARD,
            controller = qualities(List(4) { good() }, List(30) { good() }),
            recorder = ResultRecorder(),
        )
        assertEquals(DocumentCaptureCopy.Context(DocumentType.ID_CARD, isBack = false, isFinalSide = false), card.copyContext)
        assertEquals(
            DocumentCaptureCopy.lines(CaptureStage.FindDocument, DocumentCaptureCopy.Context(DocumentType.ID_CARD, isFinalSide = false)),
            DocumentCaptureCopy.lines(CaptureStage.FindDocument, card.copyContext),
        )
        assertEquals(
            R.string.deepidv_fill_the_frame_with_your_fmt,
            assertIs<UiText.Res>(DocumentCaptureCopy.lines(CaptureStage.FindDocument, card.copyContext).title).id,
        )

        card.run()
        advanceTimeBy(1_000.milliseconds)
        assertEquals(DocumentCaptureModel.Phase.CAPTURING_BACK, card.state.value.phase)
        assertEquals(DocumentCaptureCopy.Context(DocumentType.ID_CARD, isBack = true, isFinalSide = true), card.copyContext)
        assertEquals(
            R.string.deepidv_fill_the_frame_with_the_back_of_your_fmt,
            assertIs<UiText.Res>(DocumentCaptureCopy.lines(CaptureStage.FindDocument, card.copyContext).title).id,
        )
        card.dispose()

        val passport = model(type = DocumentType.PASSPORT, controller = qualities(emptyList()), recorder = ResultRecorder())
        assertEquals(DocumentCaptureCopy.Context(DocumentType.PASSPORT, isBack = false, isFinalSide = true), passport.copyContext)
        assertEquals(
            R.string.deepidv_fill_the_frame_with_your_passport_photo_page,
            assertIs<UiText.Res>(DocumentCaptureCopy.lines(CaptureStage.FindDocument, passport.copyContext).title).id,
        )
    }

    // MARK: - Android lifecycle (no iOS counterpart)

    @Test
    fun `an encoder failure that is not typed is reported as unable to process`() = runTest {
        val recorder = ResultRecorder()
        val model = model(
            type = DocumentType.PASSPORT,
            controller = qualities(List(4) { good() }),
            encoder = DocumentStillEncoding { _, _ -> throw IllegalStateException("codec unavailable") },
            recorder = recorder,
        )

        model.run()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
        assertEquals("Unable to process the captured image.", recorder.error().message)
    }

    @Test
    fun `an Error from the shutter is not swallowed`() = runTest {
        val escaped = mutableListOf<Throwable>()
        val recorder = ResultRecorder()
        val controller = qualities(List(4) { good() }).apply { stillError = OutOfMemoryError("test") }
        val model = model(
            type = DocumentType.PASSPORT,
            controller = controller,
            recorder = recorder,
            scope = escapeCatcher(escaped),
        )

        model.run()
        // advanceUntilIdle ignores background work.
        advanceTimeBy(5.seconds)

        assertIs<OutOfMemoryError>(escaped.single())
        assertNull(recorder.result, "an Error is not turned into a fallback photo")
    }

    @Test
    fun `an Error from the encoder is not swallowed`() = runTest {
        val escaped = mutableListOf<Throwable>()
        val recorder = ResultRecorder()
        val model = model(
            type = DocumentType.PASSPORT,
            controller = qualities(List(4) { good() }),
            encoder = DocumentStillEncoding { _, _ -> throw OutOfMemoryError("test") },
            recorder = recorder,
            scope = escapeCatcher(escaped),
        )

        model.run()
        // advanceUntilIdle ignores background work.
        advanceTimeBy(5.seconds)

        assertIs<OutOfMemoryError>(escaped.single())
        assertNull(recorder.result, "an Error is not turned into a capture failure")
    }

    /**
     * A scope under the test's background scope (cancelled when the test ends) that
     * collects what escapes the model instead of failing the test.
     */
    private fun TestScope.escapeCatcher(escaped: MutableList<Throwable>): CoroutineScope = CoroutineScope(
        backgroundScope.coroutineContext +
            SupervisorJob(backgroundScope.coroutineContext[Job]) +
            CoroutineExceptionHandler { _, e -> escaped += e },
    )

    @Test
    fun `cancelling twice reports once and stops the camera`() = runTest {
        val recorder = ResultRecorder()
        val controller = qualities(List(200) { searching() })
        val model = model(type = DocumentType.ID_CARD, controller = controller, recorder = recorder)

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
        val controller = qualities(List(200) { searching() })
        val model = model(type = DocumentType.ID_CARD, controller = controller, recorder = recorder)

        model.run()
        advanceTimeBy(500.milliseconds)
        model.dispose()
        advanceUntilIdle()

        assertEquals(0, recorder.count)
        assertTrue(controller.stopped)
    }

    @Test
    fun `a prompt that fails is treated as a refusal rather than escaping the loop`() = runTest {
        val recorder = ResultRecorder()
        val authorizer = object : CameraAuthorizer {
            override fun status() = CameraAuthorizationStatus.NOT_DETERMINED
            override suspend fun request(): Boolean = throw IllegalStateException("no activity")
        }
        val controller = qualities(List(4) { good() })
        val model = model(type = DocumentType.ID_CARD, controller = controller, authorizer = authorizer, recorder = recorder)

        model.run()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAMERA_PERMISSION_DENIED, recorder.error().kind)
        assertTrue(model.state.value.permissionDenied)
        assertFalse(controller.started)
    }

    @Test
    fun `a finished capture holds none of the applicant's images`() = runTest {
        // Frames that carry colour, so the model keeps a fallback frame as it goes.
        fun colourFrames(count: Int) = FakeCameraController(
            List(count) {
                CameraFrame(
                    index = it,
                    syntheticQuality = good(),
                    color = ColorFrame(width = 2, height = 2, rotationDegrees = 0, nv21 = ByteArray(6), timestampNanos = 0),
                )
            },
        )

        // Success: the images are held up to the hand-over, and not after it.
        lateinit var succeeded: DocumentCaptureModel<String>
        var heldAtHandOver = false
        val scanSpy = ScanSpy()
        succeeded = DocumentCaptureModel(
            documentType = DocumentType.ID_CARD,
            controller = qualities(List(4) { good() }, listOf(searching()), List(4) { good() }),
            evaluator = SyntheticDocumentEvaluator(),
            encoder = stubDocumentEncoder,
            tunables = DocumentCaptureTunables(
                stabilityFrameCount = 4,
                holdStillDuration = Duration.ZERO,
                sideCapturedDisplay = Duration.ZERO,
                doneDisplay = Duration.ZERO,
            ),
            timeSource = testScheduler.timeSource,
            clock = { testScheduler.currentTime / 1000.0 },
            scope = this,
            complete = { front, back, type ->
                heldAtHandOver = succeeded.holdsCaptures
                scanSpy.scan(front, back, type)
            },
            onResult = {},
        )
        succeeded.run()
        advanceUntilIdle()
        assertEquals(1, scanSpy.calls.size)
        assertTrue(heldAtHandOver, "the probe sees the images while they are in use")
        assertFalse(succeeded.holdsCaptures, "success")
        assertNull(succeeded.state.value.capturedPhoto)

        // Cancel during the back, with the front and a colour frame held.
        val cancelled = model(type = DocumentType.ID_CARD, controller = colourFrames(200), recorder = ResultRecorder())
        cancelled.run()
        advanceTimeBy(1_000.milliseconds)
        assertTrue(cancelled.holdsCaptures)
        cancelled.cancel()
        assertFalse(cancelled.holdsCaptures, "cancel")

        // An encode that fails, after colour frames have gone by.
        val failed = model(
            type = DocumentType.PASSPORT,
            controller = colourFrames(4),
            encoder = failingDocumentEncoder,
            recorder = ResultRecorder(),
        )
        failed.run()
        advanceUntilIdle()
        assertFalse(failed.holdsCaptures, "encode failure")

        // The screen going away mid-capture.
        val disposed = model(type = DocumentType.ID_CARD, controller = colourFrames(200), recorder = ResultRecorder())
        disposed.run()
        advanceTimeBy(1_000.milliseconds)
        assertTrue(disposed.holdsCaptures)
        disposed.dispose()
        assertFalse(disposed.holdsCaptures, "dispose")

        // A front the classifier swapped for a kept frame: held as the front for
        // the back, and let go with it.
        val kept = FileInput.Bytes(byteArrayOf(0x4B, 0x01))
        val swapped = model(
            type = DocumentType.ID_CARD,
            controller = colourFrames(200),
            recorder = ResultRecorder(),
            classifier = FakeClassifier(ClassifierVerdict.Go).apply { replacementPhoto = kept },
        )
        swapped.run()
        advanceTimeBy(3_000.milliseconds)
        assertEquals(DocumentCaptureModel.Phase.CAPTURING_BACK, swapped.state.value.phase)
        assertTrue(swapped.holdsCaptures)
        swapped.cancel()
        assertFalse(swapped.holdsCaptures, "classifier photo, cancel")

        // And handed over as the front on success, then let go.
        val swappedScan = ScanSpy()
        val swappedDone = model(
            type = DocumentType.PASSPORT,
            controller = colourFrames(40),
            scanSpy = swappedScan,
            recorder = ResultRecorder(),
            classifier = FakeClassifier(ClassifierVerdict.Go).apply { replacementPhoto = kept },
        )
        swappedDone.run()
        advanceUntilIdle()
        assertSame(kept, swappedScan.calls.single().front, "the classifier's photo is the one uploaded")
        assertFalse(swappedDone.holdsCaptures, "classifier photo, success")
    }

    // Final review M2: once a capture fails there is no Close button left, so the
    // model itself turns the camera (and its privacy indicator) off.
    @Test
    fun `a capture that fails stops the camera`() = runTest {
        val unencodable = qualities(List(4) { good() })
        model(
            type = DocumentType.PASSPORT,
            controller = unencodable,
            encoder = failingDocumentEncoder,
            recorder = ResultRecorder(),
        ).run()
        advanceUntilIdle()
        assertTrue(unencodable.stopped, "encode failure")

        val ended = qualities(List(6) { searching() })
        val recorder = ResultRecorder()
        model(type = DocumentType.PASSPORT, controller = ended, recorder = recorder).run()
        advanceUntilIdle()
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
        assertTrue(ended.stopped, "stream ended")
    }

    @Test
    fun `the state says when the result is out`() = runTest {
        val recorder = ResultRecorder()
        val model = model(type = DocumentType.ID_CARD, controller = qualities(List(200) { searching() }), recorder = recorder)

        model.run()
        advanceTimeBy(500.milliseconds)
        assertFalse(model.state.value.finished)

        model.cancel()
        assertTrue(model.state.value.finished)
    }
}
