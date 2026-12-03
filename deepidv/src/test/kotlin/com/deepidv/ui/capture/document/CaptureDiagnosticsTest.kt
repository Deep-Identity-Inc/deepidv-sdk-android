package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.LumaPlane
import com.deepidv.ui.capture.document.classifier.ServerBoxStatus
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptureDiagnosticsTest {

    private val detector = GradientProjectionDetector()
    private val auto = DocumentCaptureAnalyzer.aspectTargets(DocumentType.AUTO)

    /** Every fixture of [GradientProjectionDetectorTest], found or not. */
    private fun fixtures(): Map<String, LumaPlane> = mapOf(
        "landscape" to SyntheticLuma.card(card = LANDSCAPE),
        "sideways" to SyntheticLuma.card(width = 240, height = 320, card = NormRect(0.245, 0.2, 0.75, 0.8)),
        "booklet" to SyntheticLuma.card(card = NormRect(0.24, 0.2, 0.7575, 0.8)),
        "empty" to SyntheticLuma.card(card = null),
        "noise" to SyntheticLuma.card(card = null, noise = 60),
        "table edge" to SyntheticLuma.card(card = null, lines = listOf(150)),
        "low contrast" to SyntheticLuma.card(card = LANDSCAPE, fill = 70, noise = 8),
        "cut off" to SyntheticLuma.card(card = NormRect(0.45, 0.25, 1.05, 0.755)),
        "large" to SyntheticLuma.card(width = 1280, height = 960, card = LANDSCAPE),
        "on a sheet" to SyntheticLuma.card(card = SHEET, fill = 230).also { SyntheticLuma.paint(it, LANDSCAPE, 120) },
        "in a frame" to SyntheticLuma.card(card = LANDSCAPE).also { SyntheticLuma.outline(it, SHEET, 200) },
        "line across" to SyntheticLuma.card(card = LANDSCAPE, lines = listOf(30)),
        "dark card" to SyntheticLuma.card(card = LANDSCAPE, background = 220, fill = 60),
    )

    // Detector diagnostics

    @Test
    fun `describing the search never changes what is found`() {
        for ((name, plane) in fixtures()) {
            val plain = GradientProjectionDetector().detect(plane, auto)
            val diagnostics = DetectorDiagnostics()
            val described = GradientProjectionDetector().detect(plane, auto, diagnostics)

            assertEquals(plain, described, name)
            assertEquals(plain != null, diagnostics.passed, name)
            if (plain != null) {
                assertTrue(diagnostics.hasCandidate, name)
                assertEquals(plain.confidence, diagnostics.score, 1e-9, name)
            }
        }
    }

    @Test
    fun `a found card is described by the rectangle returned`() {
        val diagnostics = DetectorDiagnostics()
        val detection = assertNotNull(detector.detect(SyntheticLuma.card(card = LANDSCAPE), auto, diagnostics))

        assertEquals(DetectorDiagnostics.Outcome.FOUND, diagnostics.outcome)
        assertEquals(detection.confidence, diagnostics.score, 1e-9)
        val weakest = minOf(
            diagnostics.leftCoverage,
            diagnostics.topCoverage,
            diagnostics.rightCoverage,
            diagnostics.bottomCoverage,
        )
        assertEquals(diagnostics.score, weakest, 1e-9)
        assertEquals(detection.box.left, diagnostics.left, 0.01)
        assertEquals(detection.box.top, diagnostics.top, 0.01)
        assertEquals(detection.box.width, diagnostics.spanX, 0.01)
        assertEquals(detection.box.height, diagnostics.spanY, 0.01)
        assertTrue(abs(diagnostics.aspect - 1.586) < 0.05, "aspect ${diagnostics.aspect}")
        assertTrue(diagnostics.describe().startsWith("det=pass score="), diagnostics.describe())
    }

    @Test
    fun `noise is described by its best rectangle, below the gate`() {
        val diagnostics = DetectorDiagnostics()
        assertNull(detector.detect(SyntheticLuma.card(card = null, noise = 60), auto, diagnostics))

        assertEquals(DetectorDiagnostics.Outcome.BELOW_CONFIDENCE, diagnostics.outcome)
        assertTrue(diagnostics.hasCandidate)
        assertTrue(diagnostics.score < detector.minConfidence, "score ${diagnostics.score}")
        assertTrue(diagnostics.shapes > 0)
        assertTrue(diagnostics.describe().startsWith("det=FAIL(best below minConfidence 0.75) score="))
    }

    @Test
    fun `a card cut off by the frame edge says it lacks a fourth edge`() {
        val diagnostics = DetectorDiagnostics()
        assertNull(
            detector.detect(SyntheticLuma.card(card = NormRect(0.45, 0.25, 1.05, 0.755)), auto, diagnostics),
        )

        assertEquals(DetectorDiagnostics.Outcome.TOO_FEW_PEAKS, diagnostics.outcome)
        assertEquals(1, diagnostics.columnPeaks)
        assertEquals(
            "det=none(fewer than two edge peaks across or down) peaks=1x2 shapes=0",
            diagnostics.describe(),
        )
    }

    @Test
    fun `an empty frame has no candidate`() {
        val diagnostics = DetectorDiagnostics()
        assertNull(detector.detect(SyntheticLuma.card(card = null), auto, diagnostics))

        assertFalse(diagnostics.hasCandidate)
        assertTrue(diagnostics.describe().startsWith("det=none("), diagnostics.describe())
    }

    // The frame log

    private class Recorder(var enabled: Boolean) {
        var checks = 0
        val lines = mutableListOf<String>()
        val diagnostics = CaptureDiagnostics(isEnabled = { checks++; enabled }, write = { lines += it })
    }

    /** A detector that records whether it was asked to describe the frame. */
    private class Spy : DocumentDetector {
        val described = mutableListOf<DetectorDiagnostics?>()
        override fun detect(plane: LumaPlane, expectedAspects: List<Double>): DocumentDetection? =
            error("the evaluator calls the three-argument detect")

        override fun detect(
            plane: LumaPlane,
            expectedAspects: List<Double>,
            diagnostics: DetectorDiagnostics?,
        ): DocumentDetection? {
            described += diagnostics
            return GradientProjectionDetector().detect(plane, expectedAspects, diagnostics)
        }
    }

    private fun frame(at: Double, recorder: Recorder, spy: Spy, analyzer: DocumentCaptureAnalyzer) {
        recorder.diagnostics.begin(at)
        val evaluator = DetectorDocumentEvaluator(detector = spy, diagnostics = recorder.diagnostics)
        val quality = evaluator.quality(
            CameraFrame(index = 0, luma = SyntheticLuma.card(card = LANDSCAPE)),
            DocumentType.DRIVERS_LICENSE,
        )
        val decision = analyzer.evaluate(quality)
        recorder.diagnostics.reportFrame(
            quality, analyzer, DocumentCaptureTunables(), checksSharpness = true, decision = decision,
            verdict = null, guidance = (decision as? CaptureDecision.Guide)?.hint,
            stage = CaptureStage.FindDocument, holdProgress = 0f,
        )
    }

    @Test
    fun `when the log is off nothing is described or written`() {
        val recorder = Recorder(enabled = false)
        val spy = Spy()
        val analyzer = DocumentCaptureAnalyzer(DocumentType.DRIVERS_LICENSE)

        for (i in 0 until 8) frame(i * 0.5, recorder, spy, analyzer)

        assertTrue(recorder.lines.isEmpty())
        assertEquals(8, spy.described.size)
        assertTrue(spy.described.all { it == null }, "the detector was asked to describe a frame")
        assertFalse(recorder.diagnostics.armed)
        assertEquals(8, recorder.checks)
    }

    @Test
    fun `when on, a line at most every quarter second with the whole gate state`() {
        val recorder = Recorder(enabled = true)
        val spy = Spy()
        val analyzer = DocumentCaptureAnalyzer(DocumentType.DRIVERS_LICENSE)

        // 30 frames a second for one second.
        for (i in 0 until 30) frame(i / 30.0, recorder, spy, analyzer)

        assertEquals(4, recorder.lines.size, recorder.lines.joinToString("\n"))
        assertEquals(4, spy.described.count { it != null })
        val line = recorder.lines.first()
        assertTrue(line.startsWith("doc frame det=pass score="), line)
        for (part in listOf(" fill=", " aspect=", " glare=", " sharp=", " move=", " | gate=", " good=", " | clf=none", " | hint=", " stage=", " hold=")) {
            assertTrue(part in line, "missing '$part' in $line")
        }
    }

    @Test
    fun `a frame with no document says so`() {
        val recorder = Recorder(enabled = true)
        val analyzer = DocumentCaptureAnalyzer(DocumentType.DRIVERS_LICENSE)
        recorder.diagnostics.begin(0.0)
        val evaluator = DetectorDocumentEvaluator(diagnostics = recorder.diagnostics)
        val quality = evaluator.quality(
            CameraFrame(index = 0, luma = SyntheticLuma.card(card = null)),
            DocumentType.DRIVERS_LICENSE,
        )
        val decision = analyzer.evaluate(quality)
        recorder.diagnostics.reportFrame(
            quality, analyzer, DocumentCaptureTunables(), true, decision, null,
            CaptureGuidance.Searching, CaptureStage.FindDocument, 0f,
        )

        val line = recorder.lines.single()
        assertTrue(line.startsWith("doc frame det=none("), line)
        assertTrue("| no document | gate=Searching" in line, line)
    }

    @Test
    fun `a frame measured on the classifier's box says so`() {
        val recorder = Recorder(enabled = true)
        val analyzer = DocumentCaptureAnalyzer(DocumentType.DRIVERS_LICENSE)
        val plane = SyntheticLuma.card(card = LANDSCAPE)
        val quality = DetectorDocumentEvaluator.measure(plane, LANDSCAPE, isPortrait = false).copy(measuredOnServerBox = true)
        recorder.diagnostics.begin(0.0)
        val decision = analyzer.evaluate(quality)
        recorder.diagnostics.reportFrame(
            quality, analyzer, DocumentCaptureTunables(), true, decision, null,
            CaptureGuidance.HoldSteady, CaptureStage.HoldStill, 0f,
            serverBox = ServerBoxStatus.USED,
        )

        val line = recorder.lines.single()
        assertTrue(" det=server serverBox=used | fill=" in line, line)
        assertTrue(Regex(" move=\\S+/0\\.02\\(not gated\\)").containsMatchIn(line), line)
    }

    @Test
    fun `a missed frame says why the classifier's box was not used`() {
        val recorder = Recorder(enabled = true)
        val analyzer = DocumentCaptureAnalyzer(DocumentType.DRIVERS_LICENSE)
        val quality = CaptureQuality(documentDetected = false)
        recorder.diagnostics.begin(0.0)
        recorder.diagnostics.reportFrame(
            quality, analyzer, DocumentCaptureTunables(), true, analyzer.evaluate(quality), null,
            CaptureGuidance.Searching, CaptureStage.FindDocument, 0f,
            serverBox = ServerBoxStatus.STALE,
        )

        val line = recorder.lines.single()
        assertTrue(" serverBox=stale | no document" in line, line)
        assertFalse("det=server" in line, line)
    }

    private companion object {
        val LANDSCAPE = NormRect(0.2, 0.25, 0.8, 0.755)
        val SHEET = NormRect(0.1, 0.1, 0.9, 0.9)
    }
}
