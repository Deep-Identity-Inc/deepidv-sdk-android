package com.deepidv.ui.capture.document

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.FakeCameraController
import com.deepidv.ui.capture.LumaPlane
import com.deepidv.ui.capture.image.DocumentStillEncoding
import com.deepidv.ui.capture.page
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

// The on-device capture rules: the classifier's capture rules without a
// classifier (iOS `ClassifierWiringTests.swift`, the tests that need no
// classifier answer), and the stage, shutter and confirmation timings.

/** iOS `good`: in position, sharp and free of glare. */
private val good = CaptureQuality(documentDetected = true, fillRatio = 0.72, aspectRatio = 1.586, sharpness = 300.0, glareRatio = 0.0)

/** iOS `noDocument`. */
private val noDocument = CaptureQuality(documentDetected = false)

/** iOS `soft`: in position and steady, but under the blur bar. */
private val soft = CaptureQuality(documentDetected = true, fillRatio = 0.72, aspectRatio = 1.586, sharpness = 50.0, glareRatio = 0.0)

/** iOS `CaptureSpy`: what was completed, and the failure if there was one. */
private class CaptureSpy {
    val completed = mutableListOf<Pair<FileInput, FileInput?>>()
    var failure: DeepIDVException? = null
}

/** Records every encode: when, which frame and which window. */
private class EncoderSpy(private val now: () -> Long) {
    class Call(val time: Long, val frame: CameraFrame, val window: GuideRect?)

    val calls = mutableListOf<Call>()

    val encoder = DocumentStillEncoding { frame, window ->
        calls += Call(now(), frame, window)
        FileInput.Bytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), frame.index.toByte()))
    }
}

/** iOS `makeCapture`'s tunables: no holds and no confirmation beats. */
private fun ruleTunables(sharpnessWaitLimit: Duration = 0.8.seconds, sharpnessWindow: Duration = 2.seconds) =
    DocumentCaptureTunables(
        stabilityFrameCount = 2,
        holdStillDuration = Duration.ZERO,
        sideCapturedDisplay = Duration.ZERO,
        doneDisplay = Duration.ZERO,
        classifierHoldDuration = Duration.ZERO,
        steadyCaptureDuration = Duration.ZERO,
        sharpnessWindow = sharpnessWindow,
        sharpnessWaitLimit = sharpnessWaitLimit,
    )

/** A 4×3 luma plane: a landscape analysis frame. */
private fun landscapeLuma() = LumaPlane(width = 4, height = 3, rowStride = 4, bytes = ByteArray(12))

/** A capture frame drawn 80 % of a portrait screen's width. */
private val portraitWindow = GuideRect(0.1f, 0.3f, 0.9f, 0.6f, viewAspect = 0.75f)

class CaptureRulesTest {

    private fun TestScope.capture(
        type: DocumentType,
        captureMode: CaptureMode? = null,
        controller: FakeCameraController,
        rules: Boolean = false,
        tunables: DocumentCaptureTunables = ruleTunables(),
        encoder: DocumentStillEncoding = EncoderSpy { testScheduler.currentTime }.encoder,
        spy: CaptureSpy = CaptureSpy(),
    ) = DocumentCaptureModel<Unit>(
        documentType = type,
        captureMode = captureMode,
        controller = controller,
        evaluator = SyntheticDocumentEvaluator(),
        encoder = encoder,
        tunables = tunables,
        usesClassifierRules = rules,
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

    // MARK: - iOS ClassifierWiringTests, the classifier's rules without a classifier

    @Test
    fun `a soft moment after a sharp one waits for a sharper frame`() = runTest {
        val spy = CaptureSpy()
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(good, soft, soft, soft),
            rules = true,
            tunables = ruleTunables(sharpnessWaitLimit = 100.seconds, sharpnessWindow = 100.seconds),
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertTrue(spy.completed.isEmpty())
        assertEquals(CaptureGuidance.HoldSteady, model.state.value.guidance)
    }

    @Test
    fun `the wait ends on the next sharp frame`() = runTest {
        val spy = CaptureSpy()
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(good, soft, soft, good),
            rules = true,
            tunables = ruleTunables(sharpnessWaitLimit = 100.seconds, sharpnessWindow = 100.seconds),
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)
    }

    @Test
    fun `the wait for a sharper frame is capped`() = runTest {
        val spy = CaptureSpy()
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = qualities(good, soft, soft),
            rules = true,
            tunables = ruleTunables(sharpnessWaitLimit = Duration.ZERO, sharpnessWindow = 100.seconds),
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)
    }

    @Test
    fun `without the classifier rules the blur gate stands`() = runTest {
        val spy = CaptureSpy()
        val model = capture(
            type = DocumentType.ID_CARD,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = FakeCameraController.ofQualities(List(6) { soft }),
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        assertTrue(spy.completed.isEmpty())
        assertEquals(CaptureGuidance.HoldSteady, model.state.value.guidance)
    }

    @Test
    fun `under the classifier rules a soft back is captured once steady`() = runTest {
        val spy = CaptureSpy()
        val model = capture(
            type = DocumentType.ID_CARD,
            controller = qualities(soft, soft, noDocument, soft, soft, soft),
            rules = true,
            spy = spy,
        )
        model.run()
        advanceUntilIdle()
        val completed = assertNotNull(spy.completed.firstOrNull())
        assertNotNull(completed.second, "the back was captured")
    }

    @Test
    fun `under the classifier rules a soft passport page is captured once steady`() = runTest {
        val spy = CaptureSpy()
        val model = capture(type = DocumentType.PASSPORT, controller = qualities(soft, soft), rules = true, spy = spy)
        model.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)

        val legacySpy = CaptureSpy()
        val legacy = capture(
            type = DocumentType.PASSPORT,
            controller = FakeCameraController.ofQualities(List(6) { soft }),
            spy = legacySpy,
        )
        legacy.run()
        advanceUntilIdle()
        assertTrue(legacySpy.completed.isEmpty())
    }

    @Test
    fun `a two sided card is only final on its back`() = runTest {
        val model = capture(type = DocumentType.DRIVERS_LICENSE, controller = qualities())
        assertTrue(model.hasBack)
        assertFalse(model.isFinalSide)
    }

    @Test
    fun `the screen ends on the processing stage`() = runTest {
        val spy = CaptureSpy()
        val model = capture(type = DocumentType.PASSPORT, controller = qualities(page(), page()), rules = true, spy = spy)
        assertEquals(CaptureStage.FindDocument, model.state.value.stage)
        model.run()
        advanceUntilIdle()
        assertEquals(CaptureStage.Processing, model.state.value.stage)
    }

    @Test
    fun `an open booklet is framed for a passport`() = runTest {
        // The shapes measured around an open booklet on a tablet front camera.
        for (aspect in listOf(1.11, 1.19, 1.24)) {
            val booklet = page().copy(aspectRatio = aspect)
            val spy = CaptureSpy()
            val model = capture(type = DocumentType.PASSPORT, controller = qualities(booklet, booklet), rules = true, spy = spy)
            model.run()
            advanceUntilIdle()
            assertEquals(1, spy.completed.size, "aspect $aspect")
        }
    }

    // MARK: - Shutter, flip, done and stage timings (default tunables)

    @Test
    fun `the shutter shows eight seconds after the document is first seen`() = runTest {
        // Nothing for five seconds, then a framed but blurry card from 5.0 s on.
        val model = capture(
            type = DocumentType.PASSPORT,
            controller = FakeCameraController.ofQualities(List(49) { noDocument } + List(151) { soft }),
            tunables = DocumentCaptureTunables(),
        )
        model.run()

        advanceTo(12_900)
        assertFalse(model.state.value.manualShutterVisible, "hidden at 12.9 s")
        advanceTo(13_000)
        assertTrue(model.state.value.manualShutterVisible, "visible at 13 s")
        model.dispose()
    }

    @Test
    fun `the shutter shows at fifteen seconds even if nothing is ever seen`() = runTest {
        val model = capture(
            type = DocumentType.PASSPORT,
            controller = FakeCameraController.ofQualities(List(200) { noDocument }),
            tunables = DocumentCaptureTunables(),
        )
        model.run()

        advanceTo(14_999)
        assertFalse(model.state.value.manualShutterVisible)
        advanceTo(15_000)
        assertTrue(model.state.value.manualShutterVisible)
        model.dispose()
    }

    @Test
    fun `a manual press during the flip is ignored until the back is armed`() = runTest {
        // The card never leaves the frame, so the back arms only when the flip's
        // grace period runs out.
        val encoder = EncoderSpy { testScheduler.currentTime }
        val controller = FakeCameraController.ofQualities(List(200) { good })
        val model = capture(
            type = DocumentType.ID_CARD,
            controller = controller,
            tunables = DocumentCaptureTunables(),
            encoder = encoder.encoder,
        )
        model.run()
        advanceTo(3_000)
        val front = assertNotNull(encoder.calls.singleOrNull(), "the front was captured").time
        val flip = front + 900 // the captured-side confirmation

        advanceTo(flip + 100)
        assertEquals(DocumentCaptureModel.Phase.CAPTURING_BACK, model.state.value.phase)
        assertEquals(CaptureStage.Flip, model.state.value.stage)
        model.triggerManualCapture()

        advanceTo(flip + 1_950)
        assertEquals(1, controller.stillCount, "no photo while the back is not armed")
        assertEquals(DocumentCaptureModel.Phase.CAPTURING_BACK, model.state.value.phase)

        advanceTo(flip + 2_150)
        assertEquals(2, controller.stillCount, "the press is honoured once the back is armed")
        model.dispose()
    }

    @Test
    fun `the final side shows the done screen for 1 point 4 seconds`() = runTest {
        val encoder = EncoderSpy { testScheduler.currentTime }
        val model = capture(
            type = DocumentType.PASSPORT,
            controller = FakeCameraController.ofQualities(List(200) { good }),
            tunables = DocumentCaptureTunables(),
            encoder = encoder.encoder,
        )
        model.run()
        advanceTo(3_000)
        val captured = assertNotNull(encoder.calls.singleOrNull(), "the page was captured").time

        advanceTo(captured + 1_390)
        assertTrue(model.state.value.showSideCaptured)
        assertNotEquals(DocumentCaptureModel.Phase.PROCESSING, model.state.value.phase)

        advanceTo(captured + 1_400)
        assertFalse(model.state.value.showSideCaptured)
        assertEquals(DocumentCaptureModel.Phase.PROCESSING, model.state.value.phase)
    }

    @Test
    fun `the stage waits half a second before it changes`() = runTest {
        val tooFar = good.copy(fillRatio = 0.3)
        val model = capture(
            type = DocumentType.ID_CARD,
            controller = FakeCameraController.ofQualities(List(200) { tooFar }, frameInterval = 10.milliseconds),
            tunables = DocumentCaptureTunables(),
        )
        model.run()

        // The first reading arrives at 0.01 s.
        advanceTo(500)
        assertEquals(CaptureGuidance.MoveCloser, model.state.value.guidance)
        assertEquals(CaptureStage.FindDocument, model.state.value.stage, "still the first stage at 0.49 s")
        advanceTo(510)
        assertEquals(CaptureStage.Adjust(Adjustment.MOVE_CLOSER), model.state.value.stage)
        model.dispose()
    }

    // MARK: - Photo and window (Android)

    @Test
    fun `a failed still falls back to the last frame with colour`() = runTest {
        val colour = ColorFrame(width = 2, height = 2, rotationDegrees = 90, nv21 = ByteArray(6), timestampNanos = 0)
        val frames = listOf(
            CameraFrame(index = 0, syntheticQuality = good, color = colour),
            CameraFrame(index = 1, syntheticQuality = good),
            CameraFrame(index = 2, syntheticQuality = good),
        )
        val controller = FakeCameraController(frames).apply { stillError = DeepIDVException.captureFailed("no photo") }
        val encoder = EncoderSpy { testScheduler.currentTime }
        val spy = CaptureSpy()
        val model = capture(type = DocumentType.PASSPORT, controller = controller, encoder = encoder.encoder, spy = spy)

        model.run()
        advanceUntilIdle()

        assertEquals(1, spy.completed.size)
        assertSame(colour, encoder.calls.single().frame.color)
    }

    @Test
    fun `a failed still with no colour frame falls back to the current frame`() = runTest {
        val controller = FakeCameraController.ofQualities(listOf(good, good)).apply {
            stillError = IllegalStateException("no photo")
        }
        val encoder = EncoderSpy { testScheduler.currentTime }
        val model = capture(type = DocumentType.PASSPORT, controller = controller, encoder = encoder.encoder)

        model.run()
        advanceUntilIdle()

        assertEquals(1, encoder.calls.single().frame.index)
    }

    @Test
    fun `the photo is cut to the frame drawn on screen`() = runTest {
        val encoder = EncoderSpy { testScheduler.currentTime }
        val model = capture(type = DocumentType.PASSPORT, controller = qualities(good, good), encoder = encoder.encoder)

        model.updateGuide(portraitWindow)
        model.run()
        advanceUntilIdle()

        assertEquals(portraitWindow, encoder.calls.single().window)
    }

    @Test
    fun `a card that fills the drawn frame is close enough`() = runTest {
        // 0.4 of the camera frame is short of the 0.55 floor, but the frame drawn on
        // a portrait screen shows only 0.5625 of a landscape frame's width: the
        // card needs 0.8 × 0.5625 × 0.75 = 0.3375.
        val reading = good.copy(fillRatio = 0.4)
        fun frames() = FakeCameraController(List(4) { CameraFrame(index = it, luma = landscapeLuma(), syntheticQuality = reading) })

        val spy = CaptureSpy()
        val model = capture(type = DocumentType.ID_CARD, captureMode = CaptureMode.FRONT_ONLY, controller = frames(), spy = spy)
        model.updateGuide(portraitWindow)
        model.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)

        val unknownSpy = CaptureSpy()
        val unknown = capture(type = DocumentType.ID_CARD, captureMode = CaptureMode.FRONT_ONLY, controller = frames(), spy = unknownSpy)
        unknown.run()
        advanceUntilIdle()
        assertTrue(unknownSpy.completed.isEmpty())
        assertEquals(CaptureGuidance.MoveCloser, unknown.state.value.guidance)
    }

    @Test
    fun `a card in frames turned from the screen is never asked to turn`() = runTest {
        val upright = good.copy(isPortrait = true)
        fun frames() = FakeCameraController(List(4) { CameraFrame(index = it, luma = landscapeLuma(), syntheticQuality = upright) })

        val spy = CaptureSpy()
        val model = capture(type = DocumentType.ID_CARD, captureMode = CaptureMode.FRONT_ONLY, controller = frames(), spy = spy)
        model.updateGuide(portraitWindow)
        model.run()
        advanceUntilIdle()
        assertEquals(1, spy.completed.size)

        val unknown = capture(type = DocumentType.ID_CARD, captureMode = CaptureMode.FRONT_ONLY, controller = frames())
        unknown.run()
        advanceUntilIdle()
        assertEquals(CaptureGuidance.TurnToLandscape, unknown.state.value.guidance)
    }
}
