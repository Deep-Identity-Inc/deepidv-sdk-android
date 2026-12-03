package com.deepidv.ui.capture.document.classifier

import com.deepidv.DocumentType
import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DetectFailure
import com.deepidv.classifier.DetectResponse
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.NormRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

// The card back's presence-only calls: the same detect endpoint, crop and pacing
// as the front, but only the box is kept. No class, no verdict, no probe, and
// nothing written to the session's classifier state.
class PresenceScannerTest {

    private val made = mutableListOf<ServerBoxSource>()

    private fun scan(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            made.forEach { it.stop() }
        }
    }

    private val TestScope.now: Double get() = testScheduler.currentTime / 1000.0

    private fun TestScope.presence(
        detector: DetectSending,
        availability: ClassifierAvailability = ClassifierAvailability(),
        imaging: FakeImaging = FakeImaging().apply { size = 1000 to 600 },
        lines: MutableList<String>? = null,
    ): PresenceScanner = PresenceScanner(
        detector = detector,
        imaging = imaging,
        availability = availability,
        scope = this,
        clock = { testScheduler.currentTime / 1000.0 },
        scanId = "sess-test-1-back",
        debugEnabled = { lines != null },
        debug = { lines?.add(it) },
    ).also { made.add(it) }

    private suspend fun TestScope.run(scanner: PresenceScanner, frames: Int, step: Double = 0.5, quality: CaptureQuality = missed) {
        for (i in 0 until frames) {
            scanner.observe(colourFrame(i, quality), quality, now)
            scanner.settle()
            delay(Math.round(step * 1000))
        }
    }

    @Test
    fun `two steady answers give the box mapped into the frame`() = scan {
        val scanner = presence(ScriptedDetector(boxed(XYXY, 0.96)))
        run(scanner, frames = 1)
        run(scanner, frames = 1, step = 0.0)

        val reading = scanner.serverBox(now)

        assertEquals(ServerBoxStatus.USED, reading.status)
        val crop = ClassifierImages.cropRect(null, 1.0)
        val box = assertNotNull(reading.box)
        assertEquals(crop.left + 0.1 * crop.width, box.left, 1e-9)
        assertEquals(crop.bottom - 0.1 * crop.height, box.bottom, 1e-9)
    }

    @Test
    fun `the class is ignored whatever it names`() = scan {
        // A health card, which on the front would block capture: here only the box counts.
        val scanner = presence(ScriptedDetector(boxed(XYXY, 0.96, id = "ca_on_hc")))
        run(scanner, frames = 1)
        run(scanner, frames = 1, step = 0.0)
        assertEquals(ServerBoxStatus.USED, scanner.serverBox(now).status)
    }

    @Test
    fun `calls are paced like the front's`() = scan {
        val detector = ScriptedDetector(boxed(XYXY, 0.96))
        val scanner = presence(detector)
        // Frames every 0.125 s for 1 s: a call at 0, then one at 0.5, then at 1.0.
        run(scanner, frames = 9, step = 0.125)
        assertEquals(3, detector.requests.size)
    }

    @Test
    fun `one call at a time`() = scan {
        val detector = ScriptedDetector(boxed(XYXY, 0.96), delayMs = 2_000)
        val scanner = presence(detector)
        for (i in 0 until 8) {
            scanner.observe(colourFrame(i, missed), missed, now)
            delay(250)
        }
        assertEquals(1, detector.requests.size)
    }

    @Test
    fun `never a probe - every call is a numbered frame sent the right way up`() = scan {
        val detector = ScriptedDetector(boxed(XYXY, 0.5, id = "us_tx_dl", confidence = 0.3))
        val scanner = presence(detector)
        run(scanner, frames = 12)
        assertTrue(detector.requests.size >= 10)
        assertTrue(detector.requests.all { it.frame != null }, "no probe")
        assertTrue(detector.requests.all { it.imageB64.endsWith("-0") }, "never turned")
        assertEquals((1..detector.requests.size).toList(), detector.requests.map { it.frame })
        assertTrue(detector.requests.all { it.scanId == "sess-test-1-back" })
        assertTrue(detector.requests.all { it.method == null }, "no document type asked for")
    }

    @Test
    fun `answers are never recorded in the session's classifier state`() = scan {
        val availability = ClassifierAvailability()
        val scanner = presence(ScriptedDetector(boxed(XYXY, 0.96)), availability = availability)
        run(scanner, frames = 3)
        assertEquals(ClassifierAvailability.State.UNKNOWN, availability.state)

        val unavailable = ClassifierAvailability()
        val refused = presence(ScriptedDetector(DetectResponse.Failure(DetectFailure(404, DetectFailure.Reason.Unavailable))), availability = unavailable)
        run(refused, frames = 3)
        assertEquals(ClassifierAvailability.State.UNKNOWN, unavailable.state)
    }

    @Test
    fun `an unavailable classifier stops the calls`() = scan {
        val detector = ScriptedDetector(DetectResponse.Failure(DetectFailure(404, DetectFailure.Reason.Unavailable)))
        val scanner = presence(detector)
        run(scanner, frames = 6)
        assertEquals(1, detector.requests.size)
        assertEquals(ServerBoxReading.UNUSED, scanner.serverBox(now))
    }

    @Test
    fun `a session already known to be unavailable makes no calls`() = scan {
        val availability = ClassifierAvailability().apply {
            record(DetectResponse.Failure(DetectFailure(404, DetectFailure.Reason.Unavailable)))
        }
        val detector = ScriptedDetector(boxed(XYXY, 0.96))
        run(presence(detector, availability = availability), frames = 4)
        assertTrue(detector.requests.isEmpty())
    }

    @Test
    fun `three failed calls in a row stop the calls`() = scan {
        val detector = ScriptedDetector(DetectResponse.Failure(DetectFailure(500, DetectFailure.Reason.Failed)))
        val scanner = presence(detector)
        run(scanner, frames = 10)
        assertEquals(3, detector.requests.size)
    }

    @Test
    fun `a rate limit backs off`() = scan {
        val detector = ScriptedDetector(
            DetectResponse.Failure(DetectFailure(429, DetectFailure.Reason.RateLimited(2.seconds))),
            boxed(XYXY, 0.96),
        )
        val scanner = presence(detector)
        run(scanner, frames = 8, step = 0.25)
        // A call at 0, then none until 2 s.
        assertEquals(1, detector.requests.size)
        run(scanner, frames = 1)
        assertEquals(2, detector.requests.size)
    }

    @Test
    fun `a stopped scanner makes no more calls and hands out no box`() = scan {
        val detector = ScriptedDetector(boxed(XYXY, 0.96))
        val scanner = presence(detector)
        run(scanner, frames = 2)
        scanner.stop()
        run(scanner, frames = 3)
        assertEquals(2, detector.requests.size)
        assertEquals(ServerBoxReading.UNUSED, scanner.serverBox(now))
    }

    @Test
    fun `a frame without a colour copy is not sent`() = scan {
        val detector = ScriptedDetector(boxed(XYXY, 0.96))
        val scanner = presence(detector)
        scanner.observe(com.deepidv.ui.capture.CameraFrame(index = 0, syntheticQuality = missed), missed, now)
        scanner.settle()
        assertTrue(detector.requests.isEmpty())
    }

    @Test
    fun `the crop follows the on-device box when there is one`() = scan {
        val imaging = object : ClassifierImaging by FakeImaging() {
            val boxes = mutableListOf<NormRect?>()
            override fun prepare(frame: com.deepidv.ui.capture.ColorFrame, box: NormRect?): PreparedFrame {
                boxes += box
                return PreparedFrame(byteArrayOf(1))
            }
        }
        val scanner = PresenceScanner(
            detector = ScriptedDetector(boxed(XYXY, 0.96)),
            imaging = imaging,
            availability = ClassifierAvailability(),
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
            scanId = "s",
        ).also { made.add(it) }
        val box = NormRect(0.1, 0.3, 0.9, 0.7)
        val detected = CaptureQuality(documentDetected = true, boundingBox = box)
        scanner.observe(colourFrame(0, detected), detected, now)
        scanner.settle()
        assertEquals(listOf<NormRect?>(box), imaging.boxes)
    }

    @Test
    fun `the log marks back calls as presence-only`() = scan {
        val lines = mutableListOf<String>()
        val scanner = presence(ScriptedDetector(boxed(XYXY, 0.96)), lines = lines)
        run(scanner, frames = 2)
        val line = lines.last()
        assertTrue(line.startsWith("detect back#2 rot=0 sent=1000x600"), line)
        assertTrue(line.endsWith(" | used: side=back presence-only serverBox=used"), line)
    }

    @Test
    fun `with the log off nothing is written`() = scan {
        val lines = mutableListOf<String>()
        val scanner = PresenceScanner(
            detector = ScriptedDetector(boxed(XYXY, 0.96)),
            imaging = FakeImaging().apply { size = 1000 to 600 },
            availability = ClassifierAvailability(),
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
            scanId = "s",
            debugEnabled = { false },
            debug = { lines += it },
        ).also { made.add(it) }
        run(scanner, frames = 2)
        assertTrue(lines.isEmpty())
    }

    // The scanner hands one out for the back.

    @Test
    fun `the front scanner makes the back's presence scanner while the classifier may be used`() = scan {
        val availability = ClassifierAvailability()
        val front = DocumentClassifierScanner(
            documentType = DocumentType.DRIVERS_LICENSE,
            sessionId = "sess-test-1",
            detector = ScriptedDetector(boxed(XYXY, 0.96)),
            imaging = FakeImaging(),
            availability = availability,
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
        )
        try {
            front.stop() // as when the front photo is taken
            val back = assertNotNull(front.backBoxes(), "a stopped front still hands the back its scanner")
            made.add(back)

            availability.record(DetectResponse.Failure(DetectFailure(404, DetectFailure.Reason.Unavailable)))
            assertNull(front.backBoxes(), "not for a session the classifier is unavailable to")
        } finally {
            front.stop()
        }
    }

    private fun absentWithBox(score: Double): DetectResponse =
        DetectResponse.Answer(DetectAnswer(present = false, box = DetectAnswer.Box(XYXY, score)))

    @Test
    fun `on the back a confident box counts whatever present says`() = scan {
        // The device log: licence backs often come back present=no with a steady 0.96 box.
        val lines = mutableListOf<String>()
        val scanner = presence(ScriptedDetector(boxed(XYXY, 0.96), absentWithBox(0.96)), lines = lines)
        run(scanner, frames = 1)
        run(scanner, frames = 1, step = 0.0)

        assertEquals(ServerBoxStatus.USED, scanner.serverBox(now).status)
        assertTrue(lines.last().contains("present=no"), lines.last())
        assertTrue(lines.last().endsWith(" serverBox=used"), lines.last())
    }

    @Test
    fun `on the back a present=no box under 0_90 is not used`() = scan {
        val scanner = presence(ScriptedDetector(absentWithBox(0.86)))
        run(scanner, frames = 1)
        run(scanner, frames = 1, step = 0.0)
        assertEquals(ServerBoxStatus.LOW_SCORE, scanner.serverBox(now).status)
    }

    @Test
    fun `on the back present=no without a box is not used`() = scan {
        val scanner = presence(ScriptedDetector(boxed(XYXY, 0.96), DetectResponse.Answer(DetectAnswer(present = false))))
        run(scanner, frames = 1)
        run(scanner, frames = 1, step = 0.0)
        assertEquals(ServerBoxStatus.UNUSED, scanner.serverBox(now).status)
    }

    @Test
    fun `on the front present=no still means no box however confident`() = scan {
        val front = DocumentClassifierScanner(
            documentType = DocumentType.DRIVERS_LICENSE,
            sessionId = "sess-test-1",
            detector = ScriptedDetector(boxed(XYXY, 0.97), absentWithBox(0.97)),
            imaging = FakeImaging().apply { size = 1000 to 600 },
            availability = ClassifierAvailability(),
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
        )
        try {
            for (i in 0 until 2) {
                front.observe(colourFrame(i, missed), missed, framed = false, visionReady = false, now = now)
                front.settle()
                if (i == 0) delay(500)
            }
            assertEquals(ServerBoxStatus.UNUSED, front.serverBox(now).status)
        } finally {
            front.stop()
        }
    }

    private fun TestScope.frontScanner(detector: DetectSending) = DocumentClassifierScanner(
        documentType = DocumentType.DRIVERS_LICENSE,
        sessionId = "sess-test-1",
        detector = detector,
        imaging = FakeImaging(),
        availability = ClassifierAvailability(),
        scope = this,
        clock = { testScheduler.currentTime / 1000.0 },
    )

    private val good = CaptureQuality(
        documentDetected = true, fillRatio = 0.7, aspectRatio = 1.586, sharpness = 300.0,
        boundingBox = NormRect(0.1, 0.3, 0.9, 0.7),
    )

    @Test
    fun `a front that failed over hands the back no calls`() = scan {
        val front = frontScanner(ScriptedDetector(DetectResponse.Failure(DetectFailure(500, DetectFailure.Reason.Failed))))
        try {
            for (i in 0 until 3) {
                front.observe(colourFrame(i, good), good, framed = true, visionReady = false, now = now)
                front.settle()
                delay(500)
            }
            assertEquals(ClassifierVerdict.Off, front.verdict(now), "the front switched itself off")
            front.stop()
            assertNull(front.backBoxes())
        } finally {
            front.stop()
        }
    }

    @Test
    fun `a front that gave up waiting for an answer hands the back no calls`() = scan {
        val front = frontScanner(ScriptedDetector(boxed(XYXY, 0.96), delayMs = 3_600_000))
        try {
            for (i in 0..9) {
                front.observe(colourFrame(i, good), good, framed = true, visionReady = true, now = now)
                delay(500)
            }
            assertEquals(ClassifierVerdict.Off, front.verdict(now), "the front gave up")
            front.stop()
            assertNull(front.backBoxes())
        } finally {
            front.stop()
        }
    }

    private companion object {
        /** The card in the sent 1000x600 image: 10 % in from every side. */
        val XYXY = listOf(100.0, 60.0, 900.0, 540.0)

        val missed = CaptureQuality(documentDetected = false)

        fun boxed(xyxy: List<Double>, score: Double, id: String = "ca_on_dl", confidence: Double = 1.0): DetectResponse =
            DetectResponse.Answer(
                DetectAnswer(
                    present = true,
                    box = DetectAnswer.Box(xyxy, score),
                    documentType = DetectAnswer.DocumentTypeGuess(
                        id = if (confidence >= 0.502) id else null,
                        confidence = confidence,
                        top3 = listOf(DetectAnswer.Candidate(id, confidence)),
                    ),
                    modelVersion = "m-test",
                ),
            )
    }
}
