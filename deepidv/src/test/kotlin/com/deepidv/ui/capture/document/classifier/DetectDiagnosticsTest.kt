package com.deepidv.ui.capture.document.classifier

import com.deepidv.DocumentType
import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DetectFailure
import com.deepidv.classifier.DetectResponse
import com.deepidv.ui.capture.document.CaptureQuality
import com.deepidv.ui.capture.document.NormRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class DetectDiagnosticsTest {

    private val answer = DetectResponse.Answer(
        DetectAnswer(
            present = true,
            box = DetectAnswer.Box(listOf(128.0, 64.0, 1152.0, 576.0), score = 0.97),
            documentType = DetectAnswer.DocumentTypeGuess(
                id = "ca_on_dl",
                confidence = 0.81,
                top3 = listOf(DetectAnswer.Candidate("ca_on_dl", 0.81), DetectAnswer.Candidate("ca_on_id", 0.1)),
            ),
            modelVersion = "m-test",
        ),
    )

    @Test
    fun `the box is reported as shares of the image sent`() {
        val sent = SentImage(1280, 640, NormRect(0.0, 0.2, 1.0, 0.8), rotation = 0)

        assertEquals(
            "detect #3 rot=0 sent=1280x640 crop[l=0.00 t=0.20 r=1.00 b=0.80] -> present=yes " +
                "box[x=0.10 y=0.10 w=0.80 h=0.80 score=0.97] class=ca_on_dl conf=0.81 " +
                "top3=[ca_on_dl:0.81 ca_on_id:0.10] model=m-test",
            DetectDiagnostics.describe("#3", answer, sent),
        )
    }

    @Test
    fun `an answer without a box and a failed call are told apart`() {
        val empty = DetectResponse.Answer(DetectAnswer(present = false))
        val failed = DetectResponse.Failure(DetectFailure(429, DetectFailure.Reason.RateLimited(null)))

        assertEquals(
            "detect #1 -> present=no box=none class=- conf=- top3=[] model=-",
            DetectDiagnostics.describe("#1", empty, null),
        )
        assertEquals("detect #2 -> failure status=429 rate-limited", DetectDiagnostics.describe("#2", failed, null))
    }

    private val quality = CaptureQuality(
        documentDetected = true,
        fillRatio = 0.7,
        aspectRatio = 1.586,
        sharpness = 300.0,
        boundingBox = NormRect(0.1, 0.3, 0.9, 0.7),
    )

    private fun TestScope.scanOnce(enabled: Boolean): List<String> {
        val lines = mutableListOf<String>()
        val imaging = object : ClassifierImaging by FakeImaging() {
            override fun imageSize(frame: PreparedFrame): Pair<Int, Int> = 1280 to 640
        }
        val scanner = DocumentClassifierScanner(
            documentType = DocumentType.DRIVERS_LICENSE,
            sessionId = "sess-test-1",
            detector = ScriptedDetector(answer),
            imaging = imaging,
            availability = ClassifierAvailability(),
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
            debugEnabled = { enabled },
            debug = { lines += it },
        )
        try {
            scanner.observe(colourFrame(0, quality), quality, framed = true, visionReady = true, now = 0.0)
            testScheduler.runCurrent()
        } finally {
            scanner.stop()
        }
        return lines
    }

    @Test
    fun `with the log off an answer writes nothing`() = runTest {
        assertTrue(scanOnce(enabled = false).isEmpty())
    }

    @Test
    fun `with the log on an answer is written with how it was used`() = runTest {
        val line = scanOnce(enabled = true).single()

        assertTrue(line.startsWith("detect #1 rot=0 sent=1280x640 crop[l="), line)
        assertTrue("present=yes box[x=0.10 y=0.10 w=0.80 h=0.80 score=0.97] class=ca_on_dl" in line, line)
        assertTrue(" | used: frameGood=yes decision=identifying shown=" in line, line)
        // The first box has nothing to be steady against yet.
        assertTrue(line.endsWith(" serverBox=unsteady"), line)
    }

    @Test
    fun `the answer line says whether its box can stand in for the detector`() = runTest {
        val lines = scanTwice()

        assertTrue(lines[0].endsWith(" serverBox=unsteady"), lines[0])
        assertTrue(lines[1].endsWith(" serverBox=used"), lines[1])
    }

    private fun TestScope.scanTwice(): List<String> {
        val lines = mutableListOf<String>()
        val imaging = object : ClassifierImaging by FakeImaging() {
            override fun imageSize(frame: PreparedFrame): Pair<Int, Int> = 1280 to 640
        }
        val scanner = DocumentClassifierScanner(
            documentType = DocumentType.DRIVERS_LICENSE,
            sessionId = "sess-test-1",
            detector = ScriptedDetector(answer),
            imaging = imaging,
            availability = ClassifierAvailability(),
            scope = this,
            clock = { testScheduler.currentTime / 1000.0 },
            debugEnabled = { true },
            debug = { if (it.startsWith("detect ")) lines += it },
        )
        try {
            for (i in 0 until 2) {
                scanner.observe(colourFrame(i, quality), quality, framed = true, visionReady = false, now = i * 0.5)
                testScheduler.runCurrent()
                testScheduler.advanceTimeBy(500)
            }
        } finally {
            scanner.stop()
        }
        return lines
    }
}
