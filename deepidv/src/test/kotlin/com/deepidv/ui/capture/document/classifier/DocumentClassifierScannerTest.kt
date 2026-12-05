package com.deepidv.ui.capture.document.classifier

import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.classifier.CaptureTrigger
import com.deepidv.classifier.CaptureTrust
import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DetectFailure
import com.deepidv.classifier.DetectRequest
import com.deepidv.classifier.DetectResponse
import com.deepidv.classifier.DocumentClassKind
import com.deepidv.classifier.FrameDiagnostic
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.ColorFrame
import com.deepidv.ui.capture.document.CaptureGuidance
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.GuideRect
import com.deepidv.ui.capture.document.NormRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

// Port of DocumentClassifierScannerTests.swift (all but everyClassifierGuidanceHasCopy,
// Task 10, and theClassifierCropGrowsTheBoxAndFallsBackToTheMiddle, Task 14), driven
// with scripted classifier answers, fake image work and virtual time: no camera, no
// network. iOS awaits `settle()` and steps a manual clock; here the clock is the test
// scheduler's, so stepping it is `delay`.
class DocumentClassifierScannerTest {

    /** Every scanner a test makes, stopped at the end so `runTest` has no live child job left. */
    private val made = mutableListOf<DocumentClassifierScanner>()

    private fun scan(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            made.forEach { it.stop() }
        }
    }

    private val TestScope.now: Double get() = testScheduler.currentTime / 1000.0

    private fun TestScope.makeScanner(
        detector: DetectSending,
        type: DocumentType = DocumentType.DRIVERS_LICENSE,
        imaging: ClassifierImaging = FakeImaging(),
        availability: ClassifierAvailability = ClassifierAvailability(),
        warn: (String) -> Unit = {},
    ): DocumentClassifierScanner = DocumentClassifierScanner(
        documentType = type,
        sessionId = "sess-test-1",
        detector = detector,
        imaging = imaging,
        availability = availability,
        scope = this,
        clock = { testScheduler.currentTime / 1000.0 },
        warn = warn,
    ).also { made.add(it) }

    /**
     * Offers one good frame every [step] seconds from now, letting each call
     * finish before the next frame.
     */
    private suspend fun TestScope.run(
        scanner: DocumentClassifierScanner,
        frames: Int,
        step: Double = 0.5,
        quality: CaptureQuality = good,
        framed: Boolean? = null,
        visionReady: Boolean = true,
    ) {
        for (i in 0 until frames) {
            scanner.observe(colourFrame(i, quality), quality, framed ?: visionReady, visionReady, now)
            scanner.settle()
            delay(millis(step))
        }
    }

    // MARK: Calls and verdicts

    @Test
    fun `the first frame is sent and the verdict waits for an answer`() = scan {
        val detector = ScriptedDetector(card("ca_on_dl", 0.8))
        val scanner = makeScanner(detector)
        assertEquals(ClassifierVerdict.Hold(CaptureGuidance.Connecting), scanner.verdict(0.0))

        run(scanner, frames = 1)
        val request = assertNotNull(detector.requests.firstOrNull())
        assertEquals("img-0-0", request.imageB64)
        assertEquals(1, request.frame)
        assertEquals("dl", request.method)
        assertTrue(request.scanId.startsWith("sess-test-1-"), request.scanId)
        assertEquals(ClassifierVerdict.Hold(CaptureGuidance.Identifying), scanner.verdict(now))
    }

    @Test
    fun `calls go one at a time at most twice a second`() = scan {
        val detector = ScriptedDetector(card("ca_on_dl", 0.3))
        val scanner = makeScanner(detector)
        // Frames every 0.125 s for 1 s: a call at 0, then one at 0.5, then at 1.0.
        run(scanner, frames = 9, step = 0.125)
        assertEquals(3, detector.requests.count { it.frame != null })
    }

    @Test
    fun `a card named twice is typed and the verdict is go`() = scan {
        val availability = ClassifierAvailability()
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)), availability = availability)
        run(scanner, frames = 2)
        assertEquals(ClassifierVerdict.Go, scanner.verdict(now))
        assertEquals(ClassifierAvailability.State.AVAILABLE, availability.state)

        val front = scanner.frontCaptured(still, manual = false, now = now)
        val classification = assertNotNull(front.report.classification)
        assertEquals("ca_on_dl", classification.documentType)
        assertEquals(CaptureTrust.API, classification.trust)
        assertEquals(CaptureTrigger.AUTO, classification.captureMode)
        assertEquals(0, classification.captureRotation)
        assertEquals(2, classification.frames.size)
        assertTrue(front.report.extraFrames.isEmpty(), "extra frames are off by default")
    }

    @Test
    fun `answers on a framed but unsteady card still vote`() = scan {
        // A handheld card is rarely steady or crisp when a frame goes out: the answer
        // still counts when the card is in position, as on the web.
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)))
        run(scanner, frames = 2, framed = true, visionReady = false)
        assertEquals(ClassifierVerdict.Go, scanner.verdict(now))
    }

    @Test
    fun `answers on a card out of position do not vote`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)))
        run(scanner, frames = 2, framed = false, visionReady = false)
        assertNotEquals(ClassifierVerdict.Go, scanner.verdict(now))
    }

    @Test
    fun `a manual photo is reported as manual`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)))
        run(scanner, frames = 2)
        val front = scanner.frontCaptured(still, manual = true, now = now)
        assertEquals(CaptureTrigger.MANUAL, front.report.classification?.captureMode)
    }

    @Test
    fun `nothing confirmed reports no classification`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.3)))
        run(scanner, frames = 2)
        val front = scanner.frontCaptured(still, manual = false, now = now)
        assertNull(front.report.classification)
        assertEquals(bytes(still), bytes(front.photo))
    }

    @Test
    fun `a session without the classifier switches it off for good`() = scan {
        val availability = ClassifierAvailability()
        val detector = ScriptedDetector(DetectResponse.Failure(DetectFailure(403, DetectFailure.Reason.Unavailable)))
        val scanner = makeScanner(detector, availability = availability)
        run(scanner, frames = 4)
        assertEquals(ClassifierAvailability.State.UNAVAILABLE, availability.state)
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
        assertEquals(1, detector.requests.size, "no calls after the first refusal")

        // A later front in the same session doesn't even try.
        val next = makeScanner(detector, availability = availability)
        run(next, frames = 2)
        assertEquals(ClassifierVerdict.Off, next.verdict(now))
        assertEquals(1, detector.requests.size)
    }

    @Test
    fun `three failed calls in a row switch the side off`() = scan {
        val detector = ScriptedDetector(DetectResponse.Failure(DetectFailure(500, DetectFailure.Reason.Failed)))
        val scanner = makeScanner(detector)
        run(scanner, frames = 3)
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
        run(scanner, frames = 3)
        assertEquals(3, detector.requests.size)
    }

    @Test
    fun `a rate limit backs off before the next call`() = scan {
        val detector = ScriptedDetector(
            DetectResponse.Failure(DetectFailure(429, DetectFailure.Reason.RateLimited(null))),
            card("ca_on_dl", 0.3),
        )
        val scanner = makeScanner(detector)
        // Frames every 0.25 s: after the 429 at 0, nothing until 1 s.
        run(scanner, frames = 4, step = 0.25)
        assertEquals(1, detector.requests.size)
        run(scanner, frames = 1)
        assertEquals(2, detector.requests.size)
    }

    @Test
    fun `no answer within the wait limit falls back to on device`() = scan {
        val scanner = makeScanner(SilentDetector())
        for (i in 0..9) {
            scanner.observe(colourFrame(i, good), good, framed = true, visionReady = true, now = now)
            delay(500)
        }
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
        scanner.stop()
    }

    @Test
    fun `the wait limit only counts while the on device checks pass`() = scan {
        val scanner = makeScanner(SilentDetector())
        for (i in 0..9) {
            scanner.observe(colourFrame(i, good), good, framed = i % 3 != 0, visionReady = i % 3 != 0, now = now)
            delay(500)
        }
        assertEquals(ClassifierVerdict.Hold(CaptureGuidance.Connecting), scanner.verdict(now))
        scanner.stop()
    }

    // MARK: Health cards, other documents, upside down

    @Test
    fun `a health card blocks capture`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_hc", 0.9)))
        run(scanner, frames = 3)
        assertEquals(ClassifierVerdict.Block(CaptureGuidance.HealthCard), scanner.verdict(now))
    }

    @Test
    fun `a licence in the passport step is never let through`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("gb_dvla_dl", 0.9)), type = DocumentType.PASSPORT)
        run(scanner, frames = 12)
        assertEquals(
            ClassifierVerdict.Hold(CaptureGuidance.OtherDocument(DocumentClassKind.DRIVERS_LICENCE)),
            scanner.verdict(now),
        )
    }

    @Test
    fun `another kind of document is named then captured untyped`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("us_passport_book", 0.9)), type = DocumentType.ID_CARD)
        run(scanner, frames = 2)
        assertEquals(
            ClassifierVerdict.Hold(CaptureGuidance.OtherDocument(DocumentClassKind.PASSPORT)),
            scanner.verdict(now),
        )
        // After the untyped wait the classifier lets it through.
        run(scanner, frames = 10)
        assertEquals(ClassifierVerdict.Go, scanner.verdict(now))
        val front = scanner.frontCaptured(still, manual = false, now = now)
        assertNull(front.report.classification, "another document's type is never reported")
    }

    @Test
    fun `a card held upside down is turned and so is the photo`() = scan {
        // Upright frames score low for a wrong class; probes (no frame number) score
        // high for the real card the right way up.
        val detector = ScriptedDetector { request, _ ->
            when {
                request.frame == null -> card("ca_on_dl", 0.9)
                request.imageB64.endsWith("-180") -> card("ca_on_dl", 0.85)
                else -> card("us_tx_dl", 0.3)
            }
        }
        val scanner = makeScanner(detector)
        run(scanner, frames = 4)
        assertEquals(180, scanner.rotation)
        val probes = detector.requests.filter { it.frame == null }
        assertEquals(2, probes.size)
        assertTrue(probes.all { it.imageB64.endsWith("-180") })

        // From the flip on, frames go turned, and the card is typed.
        run(scanner, frames = 2)
        assertEquals(true, detector.requests.lastOrNull()?.imageB64?.endsWith("-180"))
        assertEquals(ClassifierVerdict.Go, scanner.verdict(now))

        val front = scanner.frontCaptured(still, manual = false, now = now)
        assertEquals(180, front.report.classification?.captureRotation)
        assertEquals(
            listOf(0xFF, 0xD8, 0x01, 0xEE).map { it.toByte() },
            bytes(front.photo),
            "the photo is turned right way up",
        )
        val frames = assertNotNull(front.report.classification?.frames)
        assertTrue(frames.any { it.decision == FrameDiagnostic.PROBE_DECISION })
    }

    @Test
    fun `a slow probe never holds up the next frame`() = scan {
        // Frames don't confirm, so probing starts; a probe then takes as long as the
        // test lets it.
        val detector = ScriptedDetector(card("us_tx_dl", 0.3))
        val slow = SlowProbes(detector)
        val scanner = makeScanner(slow)
        for (i in 0 until 8) {
            scanner.observe(colourFrame(i, good), good, framed = true, visionReady = true, now = now)
            testScheduler.runCurrent()
            delay(600)
        }
        val normal = detector.requests.count { it.frame != null }
        assertEquals(1, slow.probesStarted, "one probe at a time")
        assertTrue(normal >= 6, "frames kept going while the probe was out ($normal sent)")
        scanner.stop()
    }

    @Test
    fun `while a probe beats the frames the user is asked to turn the card`() = scan {
        // Probes beat the frames but aren't strong enough to flip.
        val detector = ScriptedDetector { request, _ ->
            if (request.frame == null) card("ca_on_dl", 0.6, named = false) else card("us_tx_dl", 0.2)
        }
        val scanner = makeScanner(detector)
        run(scanner, frames = 3)
        assertEquals(ClassifierVerdict.Hold(CaptureGuidance.WrongWay), scanner.verdict(now))
    }

    // MARK: The photo and extra frames

    @Test
    fun `a much sharper kept frame replaces a blurry still`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)), imaging = FakeImaging(stillSharpness = 100.0))
        run(scanner, frames = 3, step = 0.25) // kept frames at sharpness 300
        val front = scanner.frontCaptured(still, manual = false, now = now - 0.25)
        assertNotEquals(bytes(still), bytes(front.photo))
    }

    @Test
    fun `a sharp still is kept`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)), imaging = FakeImaging(stillSharpness = 250.0))
        run(scanner, frames = 3, step = 0.25)
        val front = scanner.frontCaptured(still, manual = false, now = now - 0.25)
        assertEquals(bytes(still), bytes(front.photo))
    }

    @Test
    fun `extra frames go with the photo only when enabled`() = scan {
        val scanner = makeScanner(
            ScriptedDetector(card("ca_on_dl", 0.8)),
            imaging = FakeImaging(stillSharpness = 250.0),
            availability = ClassifierAvailability(sendsExtraFrames = true),
        )
        run(scanner, frames = 5, step = 0.25)
        val front = scanner.frontCaptured(still, manual = false, now = now - 0.25)
        assertEquals(bytes(still), bytes(front.photo))
        assertEquals(2, front.report.extraFrames.size)
    }

    @Test
    fun `after the photo the scanner stops`() = scan {
        val detector = ScriptedDetector(card("ca_on_dl", 0.8))
        val scanner = makeScanner(detector)
        run(scanner, frames = 1)
        scanner.frontCaptured(still, manual = false, now = now)
        run(scanner, frames = 3)
        assertEquals(1, detector.requests.size)
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
    }

    // Android only (Decision 5): the scanner keeps and sends only frames that carry colour.
    @Test
    fun `a frame without a colour copy is never sent or kept`() = scan {
        val detector = ScriptedDetector(card("ca_on_dl", 0.8))
        val scanner = makeScanner(detector, imaging = FakeImaging(stillSharpness = 1.0))
        for (i in 0 until 3) {
            scanner.observe(CameraFrame(i, syntheticQuality = good), good, framed = true, visionReady = true, now = now)
            scanner.settle()
            delay(250)
        }
        assertTrue(detector.requests.isEmpty())
        val front = scanner.frontCaptured(still, manual = false, now = now - 0.25)
        assertEquals(bytes(still), bytes(front.photo), "no frame was kept to stand in for the still")
    }

    // Final review M1: no copy of the card outlives the scan.
    @Test
    fun `stopping lets go of every kept frame`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.3)))
        run(scanner, frames = 3, step = 0.25)
        assertTrue(scanner.holdsImages)
        scanner.stop()
        assertFalse(scanner.holdsImages)
    }

    @Test
    fun `the photo lets go of every kept frame`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)), imaging = FakeImaging(stillSharpness = 1.0))
        run(scanner, frames = 3, step = 0.25)
        val front = scanner.frontCaptured(still, manual = false, now = now - 0.25)
        assertNotEquals(bytes(still), bytes(front.photo), "a kept frame still stood in for the blurry still")
        assertFalse(scanner.holdsImages)
    }

    // MARK: Failures never escape (final review I1)

    @Test
    fun `a detector that keeps throwing switches the side off`() = scan {
        // A throw counts as a network error: calls 2 s apart, at 0, 2 and 4 s. The
        // card is never steady, so the wait limit plays no part.
        val detector = ThrowingDetector()
        val scanner = makeScanner(detector)
        run(scanner, frames = 10, framed = true, visionReady = false)
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
        run(scanner, frames = 6, framed = true, visionReady = false)
        assertEquals(3, detector.calls)
    }

    @Test
    fun `image work that throws while preparing a call switches the classifier off`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)), imaging = ThrowingImaging(prepare = true))
        run(scanner, frames = 2)
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
        assertNull(scanner.frontCaptured(still, manual = false, now = now).report.classification)
    }

    @Test
    fun `image work that throws while keeping a frame switches the classifier off`() = scan {
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)), imaging = ThrowingImaging(keep = true))
        run(scanner, frames = 2)
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
    }

    @Test
    fun `image work that throws while turning a probe switches the classifier off`() = scan {
        // Frames don't confirm, so a probe is due.
        val detector = ScriptedDetector(card("us_tx_dl", 0.3))
        val scanner = makeScanner(detector, imaging = ThrowingImaging(turn = true))
        run(scanner, frames = 6)
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
        assertTrue(detector.requests.none { it.frame == null }, "no probe was sent")
    }

    @Test
    fun `failing over logs one warning naming the error class but not its message`() = scan {
        val warnings = mutableListOf<String>()
        val imaging = ThrowingImaging(prepare = true, message = "Jane Doe 1990-01-01")
        val scanner = makeScanner(ScriptedDetector(card("ca_on_dl", 0.8)), imaging = imaging, warn = { warnings += it })
        run(scanner, frames = 4)
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
        assertEquals(1, warnings.size, "one line per side, however often the work throws")
        assertTrue("IllegalStateException" in warnings.single(), warnings.single())
        assertFalse("Jane" in warnings.single(), "no exception message text")
    }

    @Test
    fun `an answer that lands after stop is not applied`() = scan {
        val availability = ClassifierAvailability()
        val detector = StubbornDetector(card("ca_on_dl", 0.8), delayMs = 300)
        val scanner = makeScanner(detector, availability = availability)
        scanner.observe(colourFrame(0, good), good, framed = true, visionReady = true, now = now)
        delay(100)
        scanner.stop()
        delay(1_000)
        assertEquals(1, detector.answered, "the call ran to the end")
        assertEquals(ClassifierAvailability.State.UNKNOWN, availability.state)
        assertEquals(ClassifierVerdict.Off, scanner.verdict(now))
        assertNull(scanner.shownDocument)
    }
}

// MARK: Doubles and fixtures

/** Passes frames to [inner]; holds probes (no frame number) until cancelled. */
private class SlowProbes(private val inner: ScriptedDetector) : DetectSending {
    var probesStarted = 0
        private set

    override suspend fun detect(request: DetectRequest): DetectResponse {
        if (request.frame != null) return inner.detect(request)
        probesStarted += 1
        delay(1.hours)
        return DetectResponse.Failure(DetectFailure(0, DetectFailure.Reason.Failed))
    }
}

/** Never answers, until cancelled. */
private class SilentDetector : DetectSending {
    override suspend fun detect(request: DetectRequest): DetectResponse {
        delay(1.hours)
        return DetectResponse.Failure(DetectFailure(0, DetectFailure.Reason.Failed))
    }
}

/** Throws on every call, as a detect client with a bug would. */
private class ThrowingDetector : DetectSending {
    var calls = 0
        private set

    override suspend fun detect(request: DetectRequest): DetectResponse {
        calls += 1
        throw IllegalStateException("detect failed")
    }
}

/** Answers with [response] after [delayMs], ignoring cancellation. */
private class StubbornDetector(private val response: DetectResponse, private val delayMs: Long) : DetectSending {
    var answered = 0
        private set

    override suspend fun detect(request: DetectRequest): DetectResponse = withContext(NonCancellable) {
        delay(delayMs)
        answered += 1
        response
    }
}

/** [FakeImaging] that throws from the chosen image work, breaking the codec's promise. */
private class ThrowingImaging(
    private val prepare: Boolean = false,
    private val keep: Boolean = false,
    private val turn: Boolean = false,
    private val message: String = "image work failed",
) : ClassifierImaging by FakeImaging() {
    private val inner = FakeImaging()

    override fun prepare(frame: ColorFrame, box: NormRect?): PreparedFrame =
        if (prepare) throw IllegalStateException(message) else inner.prepare(frame, box)

    override fun keptFrame(frame: ColorFrame, window: GuideRect?): FileInput =
        if (keep) throw IllegalStateException(message) else inner.keptFrame(frame, window)

    override fun detectImage(frame: PreparedFrame, rotation: Int): String =
        if (turn && rotation != 0) throw IllegalStateException(message) else inner.detectImage(frame, rotation)
}

private val good = CaptureQuality(
    documentDetected = true,
    fillRatio = 0.7,
    aspectRatio = 1.586,
    sharpness = 300.0,
    glareRatio = 0.0,
    boundingBox = NormRect(0.1, 0.3, 0.9, 0.7),
)

private fun card(id: String, confidence: Double, named: Boolean? = null): DetectResponse = DetectResponse.Answer(
    DetectAnswer(
        present = true,
        box = DetectAnswer.Box(listOf(1.0, 2.0, 3.0, 4.0)),
        documentType = DetectAnswer.DocumentTypeGuess(
            id = if (named ?: (confidence >= 0.502)) id else null,
            confidence = confidence,
            top3 = listOf(DetectAnswer.Candidate(id, confidence), DetectAnswer.Candidate("ca_ab_id", 0.04)),
        ),
        modelVersion = "m-test",
    ),
)

private val still = FileInput.Bytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01))

private fun bytes(input: FileInput): List<Byte>? = (input as? FileInput.Bytes)?.bytes?.toList()

private fun millis(seconds: Double): Long = Math.round(seconds * 1000)
