package com.deepidv.ui.capture.document

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.R
import com.deepidv.ui.capture.CameraController
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.FakeCameraController
import com.deepidv.ui.capture.document.classifier.ClassifiedFront
import com.deepidv.ui.capture.document.classifier.ClassifierVerdict
import com.deepidv.ui.capture.document.classifier.DocumentClassifying
import com.deepidv.ui.capture.document.classifier.FakeClassifier
import com.deepidv.ui.capture.document.classifier.ShownDocument
import com.deepidv.ui.capture.image.DocumentStillEncoding
import com.deepidv.ui.capture.page
import com.deepidv.ui.document.DocumentNames
import com.deepidv.ui.localization.UiText
import com.deepidv.ui.workflow.steps.FrontCaptureReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

// How the capture model uses the classifier, with a fake one. iOS
// `ClassifierWiringTests.swift`, the model-side tests; the step-side ones are
// Task 22's, and the ones that need no classifier are in CaptureRulesTest.

/** iOS `good`: in position, sharp and free of glare. */
private val good = CaptureQuality(documentDetected = true, fillRatio = 0.72, aspectRatio = 1.586, sharpness = 300.0, glareRatio = 0.0)

/** iOS `noDocument`. */
private val noDocument = CaptureQuality(documentDetected = false)

/** iOS `soft`: in position and steady, but under the blur bar. */
private val soft = CaptureQuality(documentDetected = true, fillRatio = 0.72, aspectRatio = 1.586, sharpness = 50.0, glareRatio = 0.0)

/** iOS `CaptureSpy`: what was completed, every front report, and the failure if there was one. */
private class WiringSpy {
    val completed = mutableListOf<Pair<FileInput, FileInput?>>()
    val reports = mutableListOf<FrontCaptureReport>()
    var failure: DeepIDVException? = null
}

/** iOS `StillEncoder`: JPEG magic and the frame's index. Records when each photo was encoded. */
private class StillEncoderSpy(private val now: () -> Long) {
    val times = mutableListOf<Long>()

    val encoder = DocumentStillEncoding { frame, _ ->
        times += now()
        FileInput.Bytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), frame.index.toByte()))
    }
}

private fun bytes(input: FileInput?): List<Byte>? = (input as? FileInput.Bytes)?.bytes?.toList()

/** iOS `makeCapture`'s tunables: no holds and no confirmation beats. */
private fun noHolds() = DocumentCaptureTunables(
    stabilityFrameCount = 2,
    holdStillDuration = Duration.ZERO,
    sideCapturedDisplay = Duration.ZERO,
    doneDisplay = Duration.ZERO,
    classifierHoldDuration = Duration.ZERO,
    steadyCaptureDuration = Duration.ZERO,
)

class ClassifierWiringTest {

    private fun TestScope.capture(
        type: DocumentType,
        captureMode: CaptureMode? = null,
        controller: CameraController,
        classifier: FakeClassifier?,
        rules: Boolean = false,
        tunables: DocumentCaptureTunables = noHolds(),
        encoder: DocumentStillEncoding = StillEncoderSpy { testScheduler.currentTime }.encoder,
        spy: WiringSpy,
    ) = DocumentCaptureModel<Unit>(
        documentType = type,
        captureMode = captureMode,
        controller = controller,
        evaluator = SyntheticDocumentEvaluator(),
        encoder = encoder,
        tunables = tunables,
        classifier = classifier,
        usesClassifierRules = rules,
        onFrontCaptured = { spy.reports += it },
        timeSource = testScheduler.timeSource,
        clock = { testScheduler.currentTime / 1000.0 },
        scope = this,
        complete = { front, back, _ -> spy.completed += front to back },
        onResult = { result -> spy.failure = result.exceptionOrNull() as? DeepIDVException },
    )

    private fun qualities(vararg readings: CaptureQuality) = FakeCameraController.ofQualities(readings.toList())

    /** Runs the scheduler up to and including [millis] on the virtual clock. */
    private fun TestScope.advanceTo(millis: Long) {
        advanceTimeBy(millis - testScheduler.currentTime)
        runCurrent()
    }

    // MARK: - iOS ClassifierWiringTests, the capture model

    @Test
    fun `with the classifier off capture runs on the on device checks alone`() = runTest {
        val spy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Off)
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(good, good),
            classifier = classifier,
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)
        assertEquals(2, classifier.observed)
        assertEquals(1, spy.reports.size)
    }

    @Test
    fun `while the classifier holds nothing is captured and its guidance shows`() = runTest {
        val spy = WiringSpy()
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = FakeCameraController.ofQualities(List(6) { good }),
            classifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying)),
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertTrue(spy.completed.isEmpty())
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, spy.failure?.kind)
        assertEquals(CaptureGuidance.Identifying, model.state.value.guidance)
    }

    @Test
    fun `on device hints come before the classifiers own`() = runTest {
        val spy = WiringSpy()
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(noDocument, noDocument),
            classifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying)),
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertEquals(CaptureGuidance.Searching, model.state.value.guidance)
    }

    @Test
    fun `a blocked card is never auto captured but the shutter still works`() = runTest {
        val spy = WiringSpy()
        val blocked = capture(
            type = DocumentType.DRIVERS_LICENSE,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = FakeCameraController.ofQualities(List(6) { good }),
            classifier = FakeClassifier(ClassifierVerdict.Block(CaptureGuidance.HealthCard)),
            spy = spy,
        )
        blocked.run()
        advanceUntilIdle()
        assertTrue(spy.completed.isEmpty())
        assertEquals(CaptureGuidance.HealthCard, blocked.state.value.guidance)

        val manualSpy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Block(CaptureGuidance.HealthCard))
        val manual = capture(
            type = DocumentType.DRIVERS_LICENSE,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(good, good),
            classifier = classifier,
            spy = manualSpy,
        )
        manual.triggerManualCapture()
        manual.run()
        advanceUntilIdle()
        assertEquals(1, manualSpy.completed.size)
        assertEquals(listOf(true), classifier.captures)
    }

    @Test
    fun `when the classifier says go the front is captured with its report`() = runTest {
        val spy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Go)
        classifier.replacementPhoto = FileInput.Bytes(byteArrayOf(0x4B, 0x01))
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(good, good),
            classifier = classifier,
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        val completed = assertNotNull(spy.completed.firstOrNull())
        assertEquals(listOf<Byte>(0x4B, 0x01), bytes(completed.first), "the report's photo is uploaded")
        assertEquals(listOf(false), classifier.captures)
        assertTrue(classifier.stopped)
    }

    // Final review I1: a classifier that throws never costs the person the photo
    // (iOS's `?? FrontCaptureReport(photo: input, …)`).
    @Test
    fun `a classifier that throws over the photo leaves the still and the capture carries on`() = runTest {
        val spy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Go)
        classifier.replacementPhoto = FileInput.Bytes(byteArrayOf(0x4B, 0x01))
        classifier.captureError = IllegalStateException("classifier bug")
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_AND_BACK,
            controller = FakeCameraController.ofQualities(listOf(good, good, noDocument, good, good)),
            classifier = classifier,
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertNull(spy.failure)
        val completed = assertNotNull(spy.completed.singleOrNull())
        // The fake camera's still is its last frame.
        assertEquals(listOf(0xFF, 0xD8, 0xFF, 0x04).map { it.toByte() }, bytes(completed.first), "the encoded still")
        assertNotNull(completed.second, "the back was captured too")
        assertEquals(listOf(FrontCaptureReport(null, emptyList())), spy.reports)
    }

    @Test
    fun `with the classifier in play blur does not hold capture back`() = runTest {
        val spy = WiringSpy()
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(soft, soft),
            classifier = FakeClassifier(ClassifierVerdict.Go),
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)
    }

    /**
     * iOS checks the ID step's `usesClassifierRules` (none without a classifier,
     * on with one, off again once it is unavailable); that half is Task 22's
     * `IdStepClassifier`. Here, the model's half: the rules follow whether the
     * session gave the capture a classifier, even one that is off for this side.
     */
    @Test
    fun `the rules follow the sessions classifier`() = runTest {
        val noneSpy = WiringSpy()
        val none = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = FakeCameraController.ofQualities(List(6) { soft }),
            classifier = null,
            spy = noneSpy,
        )
        none.run()
        advanceUntilIdle()
        assertTrue(noneSpy.completed.isEmpty(), "no classifier: the blur gate stands")

        val offSpy = WiringSpy()
        val off = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(soft, soft),
            classifier = FakeClassifier(ClassifierVerdict.Off),
            spy = offSpy,
        )
        off.run()
        advanceUntilIdle()
        assertEquals(1, offSpy.completed.size, "a classifier, off for this side: its rules")
    }

    @Test
    fun `card backs never reach the classifier but passport pages do`() = runTest {
        val spy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Go)
        val card = capture(
            type = DocumentType.ID_CARD,
            controller = qualities(good, good, noDocument, good, good, good),
            classifier = classifier,
            spy = spy,
        )
        card.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)
        assertEquals(2, classifier.observed, "front frames only")

        val passportSpy = WiringSpy()
        val passportClassifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        val passport = capture(
            type = DocumentType.PASSPORT,
            controller = qualities(page(), page(), page()),
            classifier = passportClassifier,
            spy = passportSpy,
        )
        passport.run()
        advanceUntilIdle()
        assertTrue(passportSpy.completed.isEmpty(), "the classifier holds the page until it is steady")
        assertEquals(3, passportClassifier.observed)
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, passportSpy.failure?.kind)
    }

    @Test
    fun `a passport page the classifier passes is captured and reported`() = runTest {
        val spy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Go)
        val model = capture(type = DocumentType.PASSPORT, controller = qualities(page(), page()), classifier = classifier, spy = spy)
        model.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)
        assertNull(spy.completed.first().second)
        assertEquals(listOf(false), classifier.captures)
        assertEquals(1, spy.reports.size)
    }

    @Test
    fun `the recognised document and the photo reach the screen`() = runTest {
        val spy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Go)
        classifier.shown = ShownDocument(id = "ca_on_dl", confirmed = true)
        val model = capture(
            type = DocumentType.DRIVERS_LICENSE,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(good, good),
            classifier = classifier,
            spy = spy,
        )
        assertTrue(model.isFinalSide)
        model.run()
        advanceUntilIdle()
        val shown = assertNotNull(model.state.value.shownDocument)
        assertEquals(ShownDocument(id = "ca_on_dl", confirmed = true), shown)
        // The screen names it in the SDK's language: "Ontario Driver's License".
        assertEquals(
            UiText.Res(
                R.string.deepidv_fmt_fmt,
                listOf(UiText.Res(R.string.deepidv_ontario), UiText.Res(R.string.deepidv_drivers_license_title)),
            ),
            DocumentNames.label(shown.id),
        )
        assertEquals(1, spy.completed.size)
    }

    @Test
    fun `cancelling stops the classifier`() = runTest {
        val spy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        val model = capture(type = DocumentType.ID_CARD, controller = qualities(good), classifier = classifier, spy = spy)
        model.cancel()
        assertTrue(classifier.stopped)
    }

    // MARK: - Android additions

    /** Review Focus 2: the classifier can only hold capture back for a while. */
    @Test
    fun `a classifier that holds forever still offers the shutter at the ceiling`() = runTest {
        // Framed from the first frame (0.1 s): the shutter 8 s after that sighting.
        val spy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = FakeCameraController.ofQualities(List(300) { good }),
            classifier = classifier,
            tunables = DocumentCaptureTunables(),
            spy = spy,
        )
        model.run()
        advanceTo(8_099)
        assertFalse(model.state.value.manualShutterVisible, "hidden at 8.099 s")
        advanceTo(8_100)
        assertTrue(model.state.value.manualShutterVisible, "visible 8 s after the first sighting")
        assertTrue(spy.completed.isEmpty(), "the classifier still holds")

        model.triggerManualCapture()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)
        assertEquals(listOf(true), classifier.captures)
        assertEquals(1, spy.reports.size)

        // Nothing ever in view: the ceiling, 15 s.
        val emptySpy = WiringSpy()
        val emptyClassifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        val empty = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = FakeCameraController.ofQualities(List(300) { noDocument }),
            classifier = emptyClassifier,
            tunables = DocumentCaptureTunables(),
            spy = emptySpy,
        )
        val start = testScheduler.currentTime
        empty.run()
        advanceTo(start + 14_999)
        assertFalse(empty.state.value.manualShutterVisible, "hidden at 14.999 s")
        advanceTo(start + 15_000)
        assertTrue(empty.state.value.manualShutterVisible, "visible at the 15 s ceiling")

        empty.triggerManualCapture()
        advanceUntilIdle()
        assertEquals(1, emptySpy.completed.size)
        assertEquals(listOf(true), emptyClassifier.captures)
    }

    @Test
    fun `a card back is captured once steady even with a classifier`() = runTest {
        // Default holds. The front waits out the classifier hold (1.2 s); the back
        // never reaches the classifier, so it is captured once steady (1.5 s), not
        // after the 2 s hold-still of a capture without the classifier's rules.
        val encoder = StillEncoderSpy { testScheduler.currentTime }
        val spy = WiringSpy()
        val model = capture(
            type = DocumentType.DRIVERS_LICENSE,
            controller = FakeCameraController.ofQualities(List(15) { good } + noDocument + List(60) { good }),
            classifier = FakeClassifier(ClassifierVerdict.Go),
            tunables = DocumentCaptureTunables(),
            encoder = encoder.encoder,
            spy = spy,
        )
        model.run()
        advanceUntilIdle()

        assertNotNull(spy.completed.singleOrNull()?.second, "the back was captured")
        val (front, back) = encoder.times
        // Three steady frames from 0.1 s, then the classifier hold.
        assertEquals(300L + 1_200L, front)
        // The confirmation, the card leaving the frame, three steady frames, then steady for 1.5 s.
        assertEquals(front + 900L + 100L + 300L + 1_500L, back)
    }

    @Test
    fun `the model stops the classifier once`() = runTest {
        // Finished by a capture, then the screen goes away.
        val spy = WiringSpy()
        val classifier = FakeClassifier(ClassifierVerdict.Go)
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(good, good),
            classifier = classifier,
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)
        model.dispose()
        assertEquals(1, classifier.stopCount, "finish")

        // Cancelled, then the screen goes away.
        val cancelled = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        val cancelledModel = capture(
            type = DocumentType.ID_CARD,
            controller = FakeCameraController.ofQualities(List(100) { good }),
            classifier = cancelled,
            spy = WiringSpy(),
        )
        cancelledModel.run()
        advanceTo(testScheduler.currentTime + 500)
        cancelledModel.cancel()
        cancelledModel.dispose()
        assertEquals(1, cancelled.stopCount, "cancel")

        // The screen goes away mid-capture.
        val disposed = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        val disposedModel = capture(
            type = DocumentType.ID_CARD,
            controller = FakeCameraController.ofQualities(List(100) { good }),
            classifier = disposed,
            spy = WiringSpy(),
        )
        disposedModel.run()
        advanceTo(testScheduler.currentTime + 500)
        disposedModel.dispose()
        disposedModel.dispose()
        assertEquals(1, disposed.stopCount, "dispose")
        advanceUntilIdle()
        assertEquals(5, disposed.observed, "nothing reaches the classifier after the screen has gone")
    }

    @Test
    fun `no front is reported once the capture has ended`() = runTest {
        // The classifier is still working on the photo when the applicant backs out.
        val spy = WiringSpy()
        val classifier = SlowClassifier()
        val model = DocumentCaptureModel<Unit>(
            documentType = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(good, good),
            evaluator = SyntheticDocumentEvaluator(),
            encoder = StillEncoderSpy { testScheduler.currentTime }.encoder,
            tunables = noHolds(),
            classifier = classifier,
            onFrontCaptured = { spy.reports += it },
            timeSource = testScheduler.timeSource,
            clock = { testScheduler.currentTime / 1000.0 },
            scope = this,
            complete = { front, back, _ -> spy.completed += front to back },
            onResult = { result -> spy.failure = result.exceptionOrNull() as? DeepIDVException },
        )
        model.run()
        advanceTo(200)
        assertTrue(classifier.working, "the front is with the classifier")
        model.cancel()
        advanceUntilIdle()
        assertTrue(spy.reports.isEmpty())
        assertTrue(spy.completed.isEmpty())
        assertEquals(DeepIDVException.Kind.CANCELLED, spy.failure?.kind)
        assertFalse(model.holdsCaptures)
    }

    /** Goes, then takes a second over the photo, handing back a kept frame. */
    private class SlowClassifier : DocumentClassifying {
        var working = false
            private set

        override fun observe(
            frame: CameraFrame,
            quality: CaptureQuality,
            framed: Boolean,
            visionReady: Boolean,
            now: Double,
        ) = Unit

        override fun verdict(now: Double): ClassifierVerdict = ClassifierVerdict.Go

        override suspend fun frontCaptured(
            photo: FileInput,
            manual: Boolean,
            now: Double,
        ): ClassifiedFront {
            working = true
            delay(1_000)
            return ClassifiedFront(
                FileInput.Bytes(byteArrayOf(0x4B, 0x02)),
                FrontCaptureReport(null, emptyList()),
            )
        }

        override fun stop() = Unit
    }
}
