package com.deepidv.ui.capture.document

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DetectRequest
import com.deepidv.classifier.DetectResponse
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.FakeCameraController
import com.deepidv.ui.capture.LumaPlane
import com.deepidv.ui.capture.document.classifier.ClassifierAvailability
import com.deepidv.ui.capture.document.classifier.ClassifierVerdict
import com.deepidv.ui.capture.document.classifier.CodecClassifierImaging
import com.deepidv.ui.capture.document.classifier.DocumentClassifierScanner
import com.deepidv.ui.capture.document.classifier.DocumentClassifying
import com.deepidv.ui.capture.document.classifier.FakeClassifier
import com.deepidv.ui.capture.document.classifier.ScriptedDetector
import com.deepidv.ui.capture.document.classifier.ServerBoxReading
import com.deepidv.ui.capture.document.classifier.ServerBoxStatus
import com.deepidv.ui.capture.image.ImageIoCodec
import com.deepidv.ui.capture.image.PixelRect
import com.deepidv.ui.capture.image.colorFrameOf
import com.deepidv.ui.capture.image.syntheticScene
import com.deepidv.ui.capture.stubDocumentEncoder
import com.deepidv.ui.workflow.steps.FrontCaptureReport
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

// A frame the on-device detector misses is measured on the classifier's latest
// card box instead, when the classifier hands one out: fill, aspect, glare and
// sharpness are read off the live frame inside it, and everything downstream is
// as for a detected card.
class ServerBoxFallbackTest {

    private val tunables = DocumentCaptureTunables(
        stabilityFrameCount = 2,
        holdStillDuration = Duration.ZERO,
        sideCapturedDisplay = Duration.ZERO,
        doneDisplay = Duration.ZERO,
        classifierHoldDuration = Duration.ZERO,
        steadyCaptureDuration = Duration.ZERO,
    )

    /** The shipped holds and limits; only the confirmation beats are cut, so the test ends sooner. */
    private val production = DocumentCaptureTunables(sideCapturedDisplay = Duration.ZERO, doneDisplay = Duration.ZERO)

    private class Spy {
        val completed = mutableListOf<Pair<FileInput, FileInput?>>()
        val reports = mutableListOf<FrontCaptureReport>()
        var failure: DeepIDVException? = null
    }

    private fun TestScope.model(
        frames: List<CameraFrame>,
        detection: DocumentDetection?,
        classifier: DocumentClassifying?,
        detector: DocumentDetector = DocumentDetector { _, _ -> detection },
        spy: Spy = Spy(),
        tunables: DocumentCaptureTunables = this@ServerBoxFallbackTest.tunables,
        captureMode: CaptureMode = CaptureMode.FRONT_ONLY,
        frameInterval: Duration = 100.milliseconds,
    ) = DocumentCaptureModel<Unit>(
        documentType = DocumentType.DRIVERS_LICENSE,
        captureMode = captureMode,
        controller = FakeCameraController(frames, frameInterval = frameInterval),
        evaluator = DetectorDocumentEvaluator(detector = detector),
        encoder = stubDocumentEncoder,
        tunables = tunables,
        classifier = classifier,
        onFrontCaptured = { spy.reports += it },
        timeSource = testScheduler.timeSource,
        clock = { testScheduler.currentTime / 1000.0 },
        scope = this,
        complete = { front, back, _ -> spy.completed += front to back },
        onResult = { result -> spy.failure = result.exceptionOrNull() as? DeepIDVException },
    )

    private fun lumaFrames(count: Int, plane: LumaPlane = PLANE) = List(count) { CameraFrame(index = it, luma = plane) }

    // MARK: The model's seam

    @Test
    fun `a frame the detector misses is measured on a usable server box`() = runTest {
        val classifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        classifier.serverBoxReading = ServerBoxReading(ServerBoxStatus.USED, CARD)
        val model = model(lumaFrames(3), detection = null, classifier = classifier)

        model.run()
        advanceTimeBy(1.seconds)
        model.cancel()

        val quality = classifier.qualities.first()
        // Exactly as the detector-driven evaluator builds it, on the same box.
        val expected = DetectorDocumentEvaluator.measure(PLANE, CARD, isPortrait = false)
        assertEquals(expected.copy(measuredOnServerBox = true), quality)
        assertTrue(quality.documentDetected)
        assertEquals(CARD, quality.boundingBox)
        assertEquals(CARD.width, quality.fillRatio, 1e-9)
        assertEquals(1.586, quality.aspectRatio, 0.02)
        assertEquals(Offset(CARD.centerX, CARD.centerY), quality.center)
        assertFalse(quality.isPortrait)
        assertTrue(quality.sharpness > 0, "sharpness is read off the live frame")
    }

    @Test
    fun `switching between the detector and the server box does not reset the dwell`() = runTest {
        // The detector finds the card on every other frame; the server's box sits
        // 0.05 to the right of the detector's, further than the 0.02 the analyzer
        // allows between detector frames.
        val classifier = FakeClassifier(ClassifierVerdict.Go)
        val shifted = NormRect(CARD.left + 0.05, CARD.top, CARD.right + 0.05, CARD.bottom)
        classifier.serverBoxReading = ServerBoxReading(ServerBoxStatus.USED, shifted)
        var calls = 0
        val alternating = DocumentDetector { _, _ ->
            calls += 1
            if (calls % 2 == 1) DocumentDetection(CARD, isPortrait = false, confidence = 0.9) else null
        }
        val spy = Spy()
        val model = model(
            lumaFrames(20), detection = null, classifier = classifier, detector = alternating, spy = spy,
            tunables = tunables.copy(classifierHoldDuration = 500.milliseconds),
        )

        model.run()
        advanceUntilIdle()

        assertEquals(1, spy.completed.size, "captured across the switches")
        val sources = classifier.qualities.map { it.measuredOnServerBox }
        assertTrue(true in sources && false in sources, "both sources measured frames: $sources")
    }

    @Test
    fun `a server box that is taller than wide reads as a card held sideways`() = runTest {
        val classifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        val upright = NormRect(0.35, 0.1, 0.65, 0.9) // 192 x 384 px
        classifier.serverBoxReading = ServerBoxReading(ServerBoxStatus.USED, upright)
        val model = model(lumaFrames(1), detection = null, classifier = classifier)

        model.run()
        advanceTimeBy(1.seconds)
        model.cancel()

        val quality = classifier.qualities.single()
        assertTrue(quality.isPortrait)
        assertEquals(2.0, quality.aspectRatio, 1e-9)
    }

    @Test
    fun `an on-device detection always wins over the server box`() = runTest {
        val classifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        classifier.serverBoxReading = ServerBoxReading(ServerBoxStatus.USED, CARD)
        val onDevice = NormRect(0.2, 0.25, 0.8, 0.755)
        val model = model(lumaFrames(2), detection = DocumentDetection(onDevice, isPortrait = false, confidence = 0.9), classifier = classifier)

        model.run()
        advanceTimeBy(1.seconds)
        model.cancel()

        assertTrue(classifier.qualities.isNotEmpty())
        assertTrue(classifier.qualities.all { it.boundingBox == onDevice })
    }

    @Test
    fun `a server box that is not usable leaves the frame without a document`() = runTest {
        for (status in listOf(ServerBoxStatus.STALE, ServerBoxStatus.LOW_SCORE, ServerBoxStatus.UNSTEADY, ServerBoxStatus.UNUSED)) {
            val classifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
            classifier.serverBoxReading = ServerBoxReading(status)
            val model = model(lumaFrames(2), detection = null, classifier = classifier)

            model.run()
            advanceTimeBy(1.seconds)
            model.cancel()

            assertTrue(classifier.qualities.isNotEmpty())
            assertTrue(classifier.qualities.none { it.documentDetected }, "$status")
        }
    }

    @Test
    fun `a frame without a luma plane is never measured on the server box`() = runTest {
        val classifier = FakeClassifier(ClassifierVerdict.Hold(CaptureGuidance.Identifying))
        classifier.serverBoxReading = ServerBoxReading(ServerBoxStatus.USED, CARD)
        val model = model(List(2) { CameraFrame(index = it) }, detection = null, classifier = classifier)

        model.run()
        advanceTimeBy(1.seconds)
        model.cancel()

        assertTrue(classifier.qualities.none { it.documentDetected })
    }

    @Test
    fun `with no classifier a missed frame stays missed`() = runTest {
        val model = model(lumaFrames(3), detection = null, classifier = null)

        model.run()
        advanceTimeBy(1.seconds)

        assertEquals(CaptureGuidance.Searching, model.state.value.guidance)
        model.cancel()
    }

    // MARK: End to end

    @Test
    fun `a card the detector never finds is captured on the classifier's steady box`() = runTest {
        // The real scanner and image work: the "server" finds the red card in each
        // image it is sent, as the classifier does, and names it every time.
        val scene = syntheticScene(VIDEO_WIDTH, VIDEO_HEIGHT, CARD_PX)
        val color = colorFrameOf(scene, rotationDegrees = 0)
        val frames = List(30) { CameraFrame(index = it, luma = PLANE, color = color) }
        val server = ScriptedDetector { request, _ -> found(decode(request)) }
        val clock = { testScheduler.currentTime / 1000.0 }
        val scanner = DocumentClassifierScanner(
            documentType = DocumentType.DRIVERS_LICENSE,
            sessionId = "sess-serverbox",
            detector = server,
            imaging = CodecClassifierImaging(ImageIoCodec()),
            availability = ClassifierAvailability(),
            scope = this,
            clock = clock,
        )
        val spy = Spy()
        val model = model(frames, detection = null, classifier = scanner, spy = spy, frameInterval = 250.milliseconds)

        model.run()
        advanceUntilIdle()

        assertNull(spy.failure)
        assertEquals(1, spy.completed.size, "auto-capture completed")
        assertEquals("ca_on_dl", spy.reports.single().classification?.documentType)
        assertTrue(server.requests.size >= 3)
    }

    @Test
    fun `without a usable box the same card is never auto-captured`() = runTest {
        // The control: the classifier names the card but its box scores under the floor.
        val scene = syntheticScene(VIDEO_WIDTH, VIDEO_HEIGHT, CARD_PX)
        val color = colorFrameOf(scene, rotationDegrees = 0)
        val frames = List(30) { CameraFrame(index = it, luma = PLANE, color = color) }
        val server = ScriptedDetector { request, _ -> found(decode(request), score = 0.85) }
        val scanner = DocumentClassifierScanner(
            documentType = DocumentType.DRIVERS_LICENSE,
            sessionId = "sess-serverbox",
            detector = server,
            imaging = CodecClassifierImaging(ImageIoCodec()),
            availability = ClassifierAvailability(),
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
        )
        val spy = Spy()
        val model = model(
            frames, detection = null, classifier = scanner, spy = spy, frameInterval = 250.milliseconds,
            // No manual shutter in the window either.
            tunables = tunables.copy(autoCaptureTimeout = 60.seconds, manualShutterCeiling = 60.seconds),
        )

        model.run()
        advanceTimeBy(8.seconds)

        assertTrue(spy.completed.isEmpty())
        assertEquals(CaptureGuidance.Searching, model.state.value.guidance)
        model.cancel()
        advanceUntilIdle()
    }

    /** The real scanner over the real image work, answering with [server]. */
    private fun TestScope.realScanner(server: ScriptedDetector) = DocumentClassifierScanner(
        documentType = DocumentType.DRIVERS_LICENSE,
        sessionId = "sess-serverbox",
        detector = server,
        imaging = CodecClassifierImaging(ImageIoCodec()),
        availability = ClassifierAvailability(),
        scope = this,
        clock = { testScheduler.currentTime / 1000.0 },
    )

    private fun sceneFrames(count: Int): List<CameraFrame> {
        val color = colorFrameOf(syntheticScene(VIDEO_WIDTH, VIDEO_HEIGHT, CARD_PX), rotationDegrees = 0)
        return List(count) { CameraFrame(index = it, luma = PLANE, color = color) }
    }

    @Test
    fun `answers whose centres wander by 0_01 to 0_03 still auto-capture`() = runTest {
        // The server's box wanders around the card, as a real one does from frame
        // to frame: shifted right by these shares of the frame, answer after answer.
        val wander = listOf(0.0, 0.02, -0.01, 0.01, 0.03, 0.0, -0.01, 0.02)
        val server = ScriptedDetector { request, index ->
            val shift = wander[index % wander.size] * VIDEO_WIDTH // sent at the video's scale
            found(decode(request), shiftX = shift)
        }
        val spy = Spy()
        val model = model(
            sceneFrames(60), detection = null, classifier = realScanner(server), spy = spy,
            frameInterval = 250.milliseconds, tunables = production,
        )

        model.run()
        advanceUntilIdle()

        assertNull(spy.failure)
        assertEquals(1, spy.completed.size, "auto-capture completed")
        assertEquals("ca_on_dl", spy.reports.single().classification?.documentType)
    }

    @Test
    fun `answers 900 ms apart still auto-capture`() = runTest {
        val server = ScriptedDetector(delayMs = 900) { request, _ -> found(decode(request)) }
        val spy = Spy()
        val model = model(
            sceneFrames(60), detection = null, classifier = realScanner(server), spy = spy,
            frameInterval = 250.milliseconds, tunables = production,
        )

        model.run()
        advanceUntilIdle()

        assertNull(spy.failure)
        assertEquals(1, spy.completed.size, "auto-capture completed")
        assertEquals("ca_on_dl", spy.reports.single().classification?.documentType)
    }

    private companion object {
        const val VIDEO_WIDTH = 640
        const val VIDEO_HEIGHT = 480

        /** An ID-1 card 70 % of the frame's width across, in the middle. */
        val CARD_PX = PixelRect(96, 99, 544, 381)
        val CARD = NormRect(
            CARD_PX.left / VIDEO_WIDTH.toDouble(),
            CARD_PX.top / VIDEO_HEIGHT.toDouble(),
            CARD_PX.right / VIDEO_WIDTH.toDouble(),
            CARD_PX.bottom / VIDEO_HEIGHT.toDouble(),
        )

        /** The same scene in grey, with some texture so it has a sharpness. */
        val PLANE: LumaPlane = SyntheticLuma.card(VIDEO_WIDTH, VIDEO_HEIGHT, card = CARD, noise = 12)

        fun decode(request: DetectRequest): BufferedImage =
            assertNotNull(ImageIO.read(Base64.Default.decode(request.imageB64).inputStream()))

        /** The classifier's answer for [image]: the red card's box, in its pixels, and the card named. */
        fun found(image: BufferedImage, score: Double = 0.97, shiftX: Double = 0.0): DetectResponse {
            var left = Int.MAX_VALUE
            var top = Int.MAX_VALUE
            var right = -1
            var bottom = -1
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    val p = image.getRGB(x, y)
                    val red = (p shr 16) and 0xFF
                    val green = (p shr 8) and 0xFF
                    if (red > 170 && green < 90) {
                        left = minOf(left, x)
                        top = minOf(top, y)
                        right = maxOf(right, x + 1)
                        bottom = maxOf(bottom, y + 1)
                    }
                }
            }
            val box = if (right > left) {
                DetectAnswer.Box(listOf(left + shiftX, top.toDouble(), right + shiftX, bottom.toDouble()), score)
            } else {
                null
            }
            return DetectResponse.Answer(
                DetectAnswer(
                    present = box != null,
                    box = box,
                    documentType = DetectAnswer.DocumentTypeGuess(
                        id = "ca_on_dl",
                        confidence = 1.0,
                        top3 = listOf(DetectAnswer.Candidate("ca_on_dl", 1.0)),
                    ),
                    modelVersion = "m-test",
                ),
            )
        }
    }
}
