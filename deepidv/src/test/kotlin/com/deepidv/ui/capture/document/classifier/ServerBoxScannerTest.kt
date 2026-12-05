package com.deepidv.ui.capture.document.classifier

import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DetectFailure
import com.deepidv.classifier.DetectResponse
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.NormRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

// The scanner keeps the classifier's latest card boxes, mapped into the frame,
// for frames the on-device detector misses: only boxes from normal calls, and
// only fresh, confident and steady ones are handed out.
class ServerBoxScannerTest {

    private val made = mutableListOf<DocumentClassifierScanner>()

    private fun scan(body: suspend TestScope.() -> Unit) = runTest {
        try {
            body()
        } finally {
            made.forEach { it.stop() }
        }
    }

    private val TestScope.now: Double get() = testScheduler.currentTime / 1000.0

    private fun TestScope.makeScanner(detector: DetectSending, imaging: FakeImaging = sized()): DocumentClassifierScanner =
        DocumentClassifierScanner(
            documentType = DocumentType.DRIVERS_LICENSE,
            sessionId = "sess-test-1",
            detector = detector,
            imaging = imaging,
            availability = ClassifierAvailability(),
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
        ).also { made.add(it) }

    /** Offers [frames] frames the detector missed, [step] seconds apart, letting each call finish. */
    private suspend fun TestScope.run(scanner: DocumentClassifierScanner, frames: Int, step: Double = 0.5) {
        for (i in 0 until frames) {
            scanner.observe(colourFrame(i, missed), missed, framed = false, visionReady = false, now = now)
            scanner.settle()
            delay(Math.round(step * 1000))
        }
    }

    /** Steps the clock back onto the last answer: [run] leaves it [step] past it. */
    private suspend fun TestScope.runAndRead(scanner: DocumentClassifierScanner, frames: Int, at: Double = 0.0): ServerBoxReading {
        run(scanner, frames, step = 0.0)
        if (at > 0) delay(Math.round(at * 1000))
        return scanner.serverBox(now)
    }

    @Test
    fun `two steady confident answers give the box mapped into the frame`() = scan {
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.96)))

        run(scanner, frames = 1)
        val reading = runAndRead(scanner, frames = 1)

        assertEquals(ServerBoxStatus.USED, reading.status)
        // Nothing was detected, so the middle of the (square, 4x4) frame was sent.
        val crop = ClassifierImages.cropRect(null, 1.0)
        val expected = NormRect(
            crop.left + 0.1 * crop.width,
            crop.top + 0.1 * crop.height,
            crop.left + 0.9 * crop.width,
            crop.top + 0.9 * crop.height,
        )
        assertBox(expected, reading.box)
    }

    @Test
    fun `a box older than 1500 ms is stale`() = scan {
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.96)))
        run(scanner, frames = 1)
        run(scanner, frames = 1, step = 0.0)

        assertEquals(ServerBoxStatus.USED, scanner.serverBox(now + 1.5).status)
        val stale = scanner.serverBox(now + 1.51)
        assertEquals(ServerBoxStatus.STALE, stale.status)
        assertNull(stale.box)
    }

    @Test
    fun `a box scored under 0_90 is not used`() = scan {
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.89)))
        run(scanner, frames = 1)
        assertEquals(ServerBoxStatus.LOW_SCORE, runAndRead(scanner, frames = 1).status)
    }

    @Test
    fun `an answer with no card is not used`() = scan {
        val scanner = makeScanner(ScriptedDetector(DetectResponse.Answer(DetectAnswer(present = false))))
        run(scanner, frames = 1)
        assertEquals(ServerBoxStatus.UNUSED, runAndRead(scanner, frames = 1).status)
    }

    @Test
    fun `a box answered present=no is not used`() = scan {
        // A box on an answer that says no card is there says nothing.
        val absent = DetectResponse.Answer(DetectAnswer(present = false, box = DetectAnswer.Box(XYXY, 0.96)))
        val scanner = makeScanner(ScriptedDetector(absent))
        run(scanner, frames = 1)
        assertEquals(ServerBoxStatus.UNUSED, runAndRead(scanner, frames = 1).status)
    }

    @Test
    fun `one box alone is not steady`() = scan {
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.96)))
        assertEquals(ServerBoxStatus.UNUSED, scanner.serverBox(now).status, "nothing answered yet")
        assertEquals(ServerBoxStatus.UNSTEADY, runAndRead(scanner, frames = 1).status)
    }

    @Test
    fun `a box that jumped further than the server path allows is not steady`() = scan {
        // The second box is 100 px (10 % of the sent width; 9 % of the frame) to the right.
        val scanner = makeScanner(
            ScriptedDetector(boxed(XYXY, 0.96), boxed(listOf(200.0, 60.0, 1000.0, 540.0), 0.96)),
        )
        run(scanner, frames = 1)
        assertEquals(ServerBoxStatus.UNSTEADY, runAndRead(scanner, frames = 1).status)
    }

    @Test
    fun `a failed call in between breaks the steady pair`() = scan {
        val failed = DetectResponse.Failure(DetectFailure(500, DetectFailure.Reason.Failed))
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.96), failed, boxed(XYXY, 0.96)))
        run(scanner, frames = 2)
        assertEquals(ServerBoxStatus.UNSTEADY, runAndRead(scanner, frames = 1).status)
    }

    @Test
    fun `without the sent image's size there is nothing to map`() = scan {
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.96)), imaging = FakeImaging())
        run(scanner, frames = 1)
        assertEquals(ServerBoxStatus.UNUSED, runAndRead(scanner, frames = 1).status)
    }

    @Test
    fun `an upside-down probe never supplies the box`() = scan {
        // Normal frames: a weak, wrong guess with a weak box, so probes start. Probes
        // (no frame number): a confident box for the card the other way up.
        val detector = ScriptedDetector { request, _ ->
            if (request.frame == null) boxed(XYXY, 0.99, id = "us_tx_dl", confidence = 0.3) else boxed(XYXY, 0.5, id = "us_tx_dl", confidence = 0.3)
        }
        val scanner = makeScanner(detector)
        for (i in 0 until 8) {
            run(scanner, frames = 1, step = 0.25)
            assertNotEquals(ServerBoxStatus.USED, scanner.serverBox(now).status)
        }
        assertTrue(detector.requests.any { it.frame == null }, "a probe was sent")
        assertEquals(ServerBoxStatus.LOW_SCORE, scanner.serverBox(now - 0.25).status)
    }

    @Test
    fun `once the scan is turned over the box is turned back`() = scan {
        // The card is upside down: probes name it, and once the scan is turned the
        // normal frames (sent turned, "-180") carry a confident box.
        val turned = listOf(100.0, 60.0, 500.0, 300.0)
        val detector = ScriptedDetector { request, _ ->
            when {
                request.frame == null -> boxed(XYXY, 0.5, id = "ca_on_dl", confidence = 0.9)
                request.imageB64.endsWith("-180") -> boxed(turned, 0.96, id = "ca_on_dl", confidence = 0.85)
                else -> boxed(XYXY, 0.5, id = "us_tx_dl", confidence = 0.3)
            }
        }
        val scanner = makeScanner(detector)
        run(scanner, frames = 4)
        assertEquals(180, scanner.rotation)
        assertEquals(ServerBoxStatus.UNUSED, scanner.serverBox(now).status, "boxes from before the turn are dropped")

        run(scanner, frames = 1)
        val reading = runAndRead(scanner, frames = 1)

        assertEquals(ServerBoxStatus.USED, reading.status)
        // Turned back, the box is x 500..900 of 1000 and y 300..540 of 600.
        val crop = ClassifierImages.cropRect(null, 1.0)
        val expected = NormRect(
            crop.left + 0.5 * crop.width,
            crop.top + 0.5 * crop.height,
            crop.left + 0.9 * crop.width,
            crop.top + 0.9 * crop.height,
        )
        assertBox(expected, reading.box)
    }

    @Test
    fun `a stopped scanner hands out no box`() = scan {
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.96)))
        run(scanner, frames = 1)
        run(scanner, frames = 1, step = 0.0)
        assertEquals(ServerBoxStatus.USED, scanner.serverBox(now).status)

        scanner.stop()

        assertEquals(ServerBoxReading.UNUSED, scanner.serverBox(now))
    }

    @Test
    fun `a classifier that is unavailable hands out no box`() = scan {
        val unavailable = DetectResponse.Failure(DetectFailure(404, DetectFailure.Reason.Unavailable))
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.96), boxed(XYXY, 0.96), unavailable))
        run(scanner, frames = 2)
        run(scanner, frames = 1, step = 0.0)
        assertEquals(ServerBoxReading.UNUSED, scanner.serverBox(now))
    }

    @Test
    fun `the still is scored inside the server box the capture frame was measured on`() = scan {
        val imaging = sized()
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.96)), imaging)
        val box = NormRect(0.1, 0.3, 0.9, 0.7)
        val onServer = CaptureQuality(
            documentDetected = true, fillRatio = 0.8, aspectRatio = 1.586, sharpness = 300.0,
            boundingBox = box, measuredOnServerBox = true,
        )
        scanner.observe(colourFrame(0, onServer), onServer, framed = true, visionReady = true, now = now)
        scanner.settle()

        scanner.frontCaptured(FileInput.Bytes(byteArrayOf(1, 2)), manual = false, now = now)

        assertEquals(listOf<NormRect?>(box), imaging.scoredBoxes)
    }

    @Test
    fun `a still after a detector frame is scored as before`() = scan {
        val imaging = sized()
        val scanner = makeScanner(ScriptedDetector(boxed(XYXY, 0.96)), imaging)
        val detected = CaptureQuality(
            documentDetected = true, fillRatio = 0.8, aspectRatio = 1.586, sharpness = 300.0,
            boundingBox = NormRect(0.1, 0.3, 0.9, 0.7),
        )
        scanner.observe(colourFrame(0, detected), detected, framed = true, visionReady = true, now = now)
        scanner.settle()

        scanner.frontCaptured(FileInput.Bytes(byteArrayOf(1, 2)), manual = false, now = now)

        assertEquals(listOf<NormRect?>(null), imaging.scoredBoxes)
    }

    private fun assertBox(expected: NormRect, actual: NormRect?) {
        val box = assertNotNull(actual)
        assertEquals(expected.left, box.left, 1e-9)
        assertEquals(expected.top, box.top, 1e-9)
        assertEquals(expected.right, box.right, 1e-9)
        assertEquals(expected.bottom, box.bottom, 1e-9)
    }

    private companion object {
        /** The card in the sent 1000x600 image: 10 % in from every side. */
        val XYXY = listOf(100.0, 60.0, 900.0, 540.0)

        /** A frame the on-device detector found nothing in. */
        val missed = CaptureQuality(documentDetected = false)

        fun sized() = FakeImaging().apply { size = 1000 to 600 }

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
