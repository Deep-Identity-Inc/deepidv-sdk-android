package com.deepidv.ui.capture.document

import com.deepidv.CaptureMode
import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DetectFailure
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
import com.deepidv.ui.capture.document.classifier.PresenceScanner
import com.deepidv.ui.capture.document.classifier.ScriptedDetector
import com.deepidv.ui.capture.document.classifier.ServerBoxReading
import com.deepidv.ui.capture.document.classifier.ServerBoxSource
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import com.deepidv.ui.capture.document.classifier.DetectSending
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

// A card back is captured on the on-device checks alone, as before, but when the
// detector finds nothing the classifier's box can stand in: the back calls the
// detect endpoint in a presence-only mode. Its answers never classify, never
// hold capture back, and never touch the front's report.
class BackServerBoxTest {

    /** The shipped holds and limits; only the confirmation beats are cut. */
    private val tunables = DocumentCaptureTunables(sideCapturedDisplay = Duration.ZERO, doneDisplay = Duration.ZERO)

    private class Spy {
        val completed = mutableListOf<Pair<FileInput, FileInput?>>()
        val reports = mutableListOf<FrontCaptureReport>()
        var failure: DeepIDVException? = null
        var completedAt: Long? = null
    }

    /**
     * The detector finds the card on the front; on the back only when [backFound].
     * The front is captured once the first frame is decided, so every later
     * frame is the back's.
     */
    private class Detector(private val backFound: Boolean) : DocumentDetector {
        var onBack = false

        override fun detect(plane: LumaPlane, expectedAspects: List<Double>): DocumentDetection? =
            if (!onBack || backFound) DocumentDetection(CARD, isPortrait = false, confidence = 0.9) else null
    }

    private fun TestScope.model(
        classifier: DocumentClassifying?,
        detector: Detector,
        spy: Spy,
        frames: Int = 80,
        tunables: DocumentCaptureTunables = this@BackServerBoxTest.tunables,
        onComplete: () -> Unit = {},
    ) = DocumentCaptureModel<Unit>(
        documentType = DocumentType.DRIVERS_LICENSE,
        captureMode = CaptureMode.FRONT_AND_BACK,
        controller = FakeCameraController(sceneFrames(frames), frameInterval = 250.milliseconds),
        evaluator = DetectorDocumentEvaluator(detector = detector),
        encoder = stubDocumentEncoder,
        tunables = tunables,
        classifier = classifier,
        usesClassifierRules = true,
        onFrontCaptured = {
            spy.reports += it
            detector.onBack = true
        },
        timeSource = testScheduler.timeSource,
        clock = { testScheduler.currentTime / 1000.0 },
        scope = this,
        complete = { front, back, _ ->
            onComplete()
            spy.completed += front to back
            spy.completedAt = testScheduler.currentTime
        },
        onResult = { result -> spy.failure = result.exceptionOrNull() as? DeepIDVException },
    )

    private fun TestScope.presence(server: DetectSending, availability: ClassifierAvailability = ClassifierAvailability()) =
        PresenceScanner(
            detector = server,
            imaging = CodecClassifierImaging(ImageIoCodec()),
            availability = availability,
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
            scanId = "sess-back",
        )

    /** Runs a capture whose front classifier says go and hands the back [back]; when the back was captured (ms). */
    private fun TestScope.capture(back: ServerBoxSource?, backFound: Boolean, spy: Spy = Spy()): Spy {
        val front = FakeClassifier(ClassifierVerdict.Go).apply { backSource = back }
        model(front, Detector(backFound), spy).run()
        advanceUntilIdle()
        assertNull(spy.failure)
        return spy
    }

    /** When the back is captured (virtual ms) with the back's source made by [back]: each run on its own test clock. */
    private fun completedAt(backFound: Boolean, back: TestScope.() -> ServerBoxSource?): Long? {
        var at: Long? = null
        runTest { at = capture(back(), backFound).completedAt }
        return assertNotNull(at, "the back was captured")
    }

    /** Today's back: no presence calls at all. */
    private fun baseline(backFound: Boolean): Long? = completedAt(backFound) { null }

    @Test
    fun `a back the detector never finds is captured on the server's steady box`() = runTest {
        val server = ScriptedDetector { request, _ -> found(decode(request)) }
        val spy = capture(presence(server), backFound = false)

        assertEquals(1, spy.completed.size)
        assertNotNull(spy.completed.single().second, "the back was captured")
        assertTrue(server.requests.isNotEmpty())
        assertTrue(server.requests.all { it.frame != null }, "no probe on the back")
    }

    @Test
    fun `a back answered present=yes and present=no with the same steady box is captured`() = runTest {
        // As on the device: every third answer says present=no but boxes the card the same, at 0.96.
        val server = ScriptedDetector { request, index ->
            val answer = (found(decode(request)) as DetectResponse.Answer).answer
            DetectResponse.Answer(answer.copy(present = index % 3 != 1, box = answer.box?.copy(score = 0.96)))
        }
        val spy = capture(presence(server), backFound = false)

        assertNotNull(spy.completed.singleOrNull()?.second, "the back was captured")
        assertTrue(server.requests.size >= 3)
    }

    @Test
    fun `without the server a back the detector never finds is not auto-captured`() = runTest {
        // The control for the test above: today's behaviour.
        val spy = Spy()
        model(FakeClassifier(ClassifierVerdict.Go), Detector(backFound = false), spy, frames = 40).run()
        advanceTimeBy(9.seconds)
        assertTrue(spy.completed.isEmpty())
    }

    @Test
    fun `a back answered present=no throughout is captured exactly as today`() {
        val server = ScriptedDetector(DetectResponse.Answer(DetectAnswer(present = false)))
        assertEquals(baseline(backFound = true), completedAt(backFound = true) { presence(server) })
        assertTrue(server.requests.isNotEmpty(), "the back did ask")
    }

    @Test
    fun `server errors, rate limits and refusals never hold the back`() {
        val expected = baseline(backFound = true)
        val failures = listOf(
            DetectFailure(500, DetectFailure.Reason.Failed),
            DetectFailure(0, DetectFailure.Reason.Failed),
            DetectFailure(429, DetectFailure.Reason.RateLimited(4.seconds)),
            DetectFailure(404, DetectFailure.Reason.Unavailable),
        )
        for (failure in failures) {
            val server = ScriptedDetector(DetectResponse.Failure(failure))
            assertEquals(expected, completedAt(backFound = true) { presence(server) }, "$failure")
            assertTrue(server.requests.isNotEmpty())
        }
    }

    @Test
    fun `a slow server never holds the back`() {
        val server = ScriptedDetector(delayMs = 60_000) { _, _ -> DetectResponse.Answer(DetectAnswer(present = false)) }
        assertEquals(baseline(backFound = true), completedAt(backFound = true) { presence(server) })
    }

    @Test
    fun `another document's class on the back is ignored`() = runTest {
        // The server boxes the back steadily but names a health card, which on the
        // front would block capture.
        val server = ScriptedDetector { request, _ -> found(decode(request), id = "ca_on_hc") }
        val spy = Spy()
        val front = FakeClassifier(ClassifierVerdict.Go).apply { backSource = presence(server) }
        val model = model(front, Detector(backFound = false), spy)
        val stages = mutableListOf<CaptureStage>()
        backgroundScope.launch { model.state.collect { stages += it.stage } }

        model.run()
        advanceUntilIdle()

        assertNotNull(spy.completed.singleOrNull()?.second, "the back was captured")
        assertTrue(stages.none { it is CaptureStage.HealthCard || it is CaptureStage.WrongDocument }, "$stages")
        assertEquals(1, spy.reports.size, "only the front's report")
    }

    @Test
    fun `another document's class on a back the detector finds changes nothing`() {
        val server = ScriptedDetector { request, _ -> found(decode(request), id = "us_passport_book") }
        assertEquals(baseline(backFound = true), completedAt(backFound = true) { presence(server) })
    }

    @Test
    fun `the back's presence calls are asked for once, at the flip, and stopped at the end`() = runTest {
        val source = RecordingSource()
        val front = FakeClassifier(ClassifierVerdict.Go).apply { backSource = source }
        val spy = Spy()
        val model = model(front, Detector(backFound = true), spy)

        model.run()
        advanceUntilIdle()

        assertEquals(1, front.backBoxesAsked)
        assertTrue(source.observed > 0, "the back's frames reach it")
        assertEquals(1, source.stops)
        assertEquals(1, spy.reports.size)
    }

    @Test
    fun `a one-sided document never asks for back calls`() = runTest {
        val front = FakeClassifier(ClassifierVerdict.Go).apply { backSource = RecordingSource() }
        val model = DocumentCaptureModel<Unit>(
            documentType = DocumentType.DRIVERS_LICENSE,
            captureMode = CaptureMode.FRONT_ONLY,
            controller = FakeCameraController(sceneFrames(20), frameInterval = 250.milliseconds),
            evaluator = DetectorDocumentEvaluator(detector = Detector(backFound = true)),
            encoder = stubDocumentEncoder,
            tunables = tunables,
            classifier = front,
            timeSource = testScheduler.timeSource,
            clock = { testScheduler.currentTime / 1000.0 },
            scope = this,
            complete = { _, _, _ -> },
            onResult = {},
        )
        model.run()
        advanceUntilIdle()
        assertEquals(0, front.backBoxesAsked)
    }

    @Test
    fun `a back source that throws is dropped and the back is captured as today`() {
        val expected = baseline(backFound = true)
        var at: Long? = null
        runTest {
            val front = object : DocumentClassifying by FakeClassifier(ClassifierVerdict.Go) {
                override fun backBoxes(): ServerBoxSource = error("broken")
            }
            val spy = Spy()
            model(front, Detector(backFound = true), spy).run()
            advanceUntilIdle()
            at = spy.completedAt
        }
        assertEquals(expected, at)
    }

    @Test
    fun `with no classifier the back is as before`() = runTest {
        val spy = Spy()
        model(classifier = null, detector = Detector(backFound = false), spy = spy, frames = 40).run()
        advanceTimeBy(9.seconds)
        assertTrue(spy.completed.isEmpty(), "nothing stands in for the detector")
    }

    /** [inner], counting its stops and noting when it first handed out a usable box. */
    private class Tracking(private val inner: ServerBoxSource) : ServerBoxSource by inner {
        var stops = 0
        var firstUsedAt: Double? = null

        override fun serverBox(now: Double): ServerBoxReading =
            inner.serverBox(now).also { if (it.box != null && firstUsedAt == null) firstUsedAt = now }

        override fun stop() {
            stops += 1
            inner.stop()
        }
    }

    /** A server that never answers, noting each call's job. */
    private class Hanging : DetectSending {
        val calls = mutableListOf<Job>()

        override suspend fun detect(request: DetectRequest): DetectResponse {
            calls += assertNotNull(currentCoroutineContext()[Job])
            awaitCancellation()
        }
    }

    @Test
    fun `an auto-captured back stops its calls before the upload`() = runTest {
        val server = Hanging()
        val back = Tracking(presence(server))
        var stoppedFirst: Boolean? = null
        val spy = Spy()
        val front = FakeClassifier(ClassifierVerdict.Go).apply { backSource = back }
        model(front, Detector(backFound = true), spy, onComplete = {
            stoppedFirst = back.stops == 1 && server.calls.isNotEmpty() && server.calls.all { it.isCancelled }
        }).run()
        advanceUntilIdle()

        assertNotNull(spy.completed.singleOrNull()?.second, "the back was captured")
        assertEquals(true, stoppedFirst, "stopped ${back.stops}, calls ${server.calls.map { it.isCancelled }}")
        assertEquals(1, back.stops, "once")
    }

    @Test
    fun `a back taken with the shutter stops its calls before the upload`() = runTest {
        val server = Hanging()
        val back = Tracking(presence(server))
        var stoppedFirst: Boolean? = null
        val spy = Spy()
        val front = FakeClassifier(ClassifierVerdict.Go).apply { backSource = back }
        val model = model(front, Detector(backFound = false), spy, onComplete = {
            stoppedFirst = back.stops == 1 && server.calls.all { it.isCancelled }
        })
        model.run()
        advanceTimeBy(8.seconds)
        assertTrue(server.calls.isNotEmpty() && server.calls.none { it.isCancelled }, "a back call is out")

        model.triggerManualCapture()
        advanceUntilIdle()

        assertNotNull(spy.completed.singleOrNull()?.second, "the back was captured")
        assertEquals(true, stoppedFirst)
    }

    @Test
    fun `the back's manual shutter shows the auto-capture timeout after the first server-box frame`() = runTest {
        // The ruling: as on the front, a frame measured on the server's box counts as
        // the document seen, which brings the shutter forward from the side's ceiling.
        val server = ScriptedDetector { request, _ -> found(decode(request)) }
        val back = Tracking(presence(server))
        val front = FakeClassifier(ClassifierVerdict.Go).apply { backSource = back }
        // The back never auto-captures, so the shutter is the only way on.
        val held = tunables.copy(steadyCaptureDuration = 60.seconds)
        val model = model(front, Detector(backFound = false), Spy(), tunables = held)
        var flipAt: Long? = null
        var shownAt: Long? = null
        backgroundScope.launch {
            model.state.collect {
                if (it.phase == DocumentCaptureModel.Phase.CAPTURING_BACK && flipAt == null) flipAt = testScheduler.currentTime
                if (flipAt != null && it.manualShutterVisible && shownAt == null) shownAt = testScheduler.currentTime
            }
        }

        model.run()
        advanceTimeBy(20.seconds)
        model.cancel()

        val firstUsed = assertNotNull(back.firstUsedAt, "a back frame was measured on the server's box")
        val shown = assertNotNull(shownAt)
        assertEquals(Math.round(firstUsed * 1000) + held.autoCaptureTimeout.inWholeMilliseconds, shown)
        assertTrue(shown < assertNotNull(flipAt) + held.manualShutterCeiling.inWholeMilliseconds, "sooner than the ceiling")
    }

    @Test
    fun `without the server the back's manual shutter shows at the side's ceiling`() = runTest {
        val model = model(FakeClassifier(ClassifierVerdict.Go), Detector(backFound = false), Spy(), tunables = tunables.copy(steadyCaptureDuration = 60.seconds))
        var flipAt: Long? = null
        var shownAt: Long? = null
        backgroundScope.launch {
            model.state.collect {
                if (it.phase == DocumentCaptureModel.Phase.CAPTURING_BACK && flipAt == null) flipAt = testScheduler.currentTime
                if (flipAt != null && it.manualShutterVisible && shownAt == null) shownAt = testScheduler.currentTime
            }
        }

        model.run()
        advanceTimeBy(20.seconds)
        model.cancel()

        assertEquals(assertNotNull(flipAt) + tunables.manualShutterCeiling.inWholeMilliseconds, shownAt)
    }

    // End to end: the real front scanner hands the back its presence scanner.

    @Test
    fun `back answers never change the front's report or the session's classifier state`() = runTest {
        val availability = ClassifierAvailability()
        var onBack = false
        val server = ScriptedDetector { request, _ ->
            if (!onBack) {
                found(decode(request), id = "ca_on_dl")
            } else {
                // The back: a steady box naming another document, then a refusal.
                if (backCalls++ < 10) {
                    found(decode(request), id = "ca_on_hc")
                } else {
                    DetectResponse.Failure(DetectFailure(404, DetectFailure.Reason.Unavailable))
                }
            }
        }
        val scanner = DocumentClassifierScanner(
            documentType = DocumentType.DRIVERS_LICENSE,
            sessionId = "sess-e2e",
            detector = server,
            imaging = CodecClassifierImaging(ImageIoCodec()),
            availability = availability,
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
        )
        val detector = Detector(backFound = false)
        val spy = Spy()
        val model = DocumentCaptureModel<Unit>(
            documentType = DocumentType.DRIVERS_LICENSE,
            captureMode = CaptureMode.FRONT_AND_BACK,
            controller = FakeCameraController(sceneFrames(80), frameInterval = 250.milliseconds),
            evaluator = DetectorDocumentEvaluator(detector = detector),
            encoder = stubDocumentEncoder,
            tunables = tunables,
            classifier = scanner,
            onFrontCaptured = {
                spy.reports += it
                detector.onBack = true
                onBack = true
            },
            timeSource = testScheduler.timeSource,
            clock = { testScheduler.currentTime / 1000.0 },
            scope = this,
            complete = { front, back, _ -> spy.completed += front to back },
            onResult = { result -> spy.failure = result.exceptionOrNull() as? DeepIDVException },
        )

        model.run()
        advanceUntilIdle()

        assertNull(spy.failure)
        assertNotNull(spy.completed.singleOrNull()?.second, "the back was captured on the server's box")
        val report = spy.reports.single()
        assertEquals("ca_on_dl", report.classification?.documentType)
        assertEquals(ClassifierAvailability.State.AVAILABLE, availability.state, "the back's refusal is not recorded")
        val backScans = server.requests.map { it.scanId }.distinct()
        assertEquals(2, backScans.size, "the back is its own scan: $backScans")
        assertTrue(backCalls > 0)
    }

    private var backCalls = 0

    /** A back source that records what it is told and never has a box. */
    private class RecordingSource : ServerBoxSource {
        var observed = 0
        var stops = 0

        override fun observe(frame: CameraFrame, quality: CaptureQuality, now: Double) {
            observed += 1
        }

        override fun serverBox(now: Double): ServerBoxReading = ServerBoxReading.UNUSED

        override fun stop() {
            stops += 1
        }
    }

    private companion object {
        const val VIDEO_WIDTH = 640
        const val VIDEO_HEIGHT = 480

        val CARD_PX = PixelRect(96, 99, 544, 381)
        val CARD = NormRect(
            CARD_PX.left / VIDEO_WIDTH.toDouble(),
            CARD_PX.top / VIDEO_HEIGHT.toDouble(),
            CARD_PX.right / VIDEO_WIDTH.toDouble(),
            CARD_PX.bottom / VIDEO_HEIGHT.toDouble(),
        )

        val PLANE: LumaPlane = SyntheticLuma.card(VIDEO_WIDTH, VIDEO_HEIGHT, card = CARD, noise = 12)

        fun sceneFrames(count: Int): List<CameraFrame> {
            val color = colorFrameOf(syntheticScene(VIDEO_WIDTH, VIDEO_HEIGHT, CARD_PX), rotationDegrees = 0)
            return List(count) { CameraFrame(index = it, luma = PLANE, color = color) }
        }

        fun decode(request: DetectRequest): BufferedImage =
            assertNotNull(ImageIO.read(Base64.Default.decode(request.imageB64).inputStream()))

        /** The red card's box in [image], in its pixels, naming [id]. */
        fun found(image: BufferedImage, id: String = "ca_on_dl"): DetectResponse {
            var left = Int.MAX_VALUE
            var top = Int.MAX_VALUE
            var right = -1
            var bottom = -1
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    val p = image.getRGB(x, y)
                    if (((p shr 16) and 0xFF) > 170 && ((p shr 8) and 0xFF) < 90) {
                        left = minOf(left, x)
                        top = minOf(top, y)
                        right = maxOf(right, x + 1)
                        bottom = maxOf(bottom, y + 1)
                    }
                }
            }
            val box = if (right > left) DetectAnswer.Box(listOf(left, top, right, bottom).map { it.toDouble() }, 0.97) else null
            return DetectResponse.Answer(
                DetectAnswer(
                    present = box != null,
                    box = box,
                    documentType = DetectAnswer.DocumentTypeGuess(id = id, confidence = 1.0, top3 = listOf(DetectAnswer.Candidate(id, 1.0))),
                    modelVersion = "m-test",
                ),
            )
        }
    }
}
