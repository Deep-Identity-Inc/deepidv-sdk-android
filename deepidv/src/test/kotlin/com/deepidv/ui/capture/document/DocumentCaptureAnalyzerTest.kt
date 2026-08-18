package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.ui.capture.framedDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DocumentCaptureAnalyzerTest {

    private fun analyzer(
        type: DocumentType = DocumentType.ID_CARD,
        tunables: DocumentCaptureTunables = DocumentCaptureTunables(),
    ) = DocumentCaptureAnalyzer(type, tunables)

    @Test
    fun `nothing in frame asks the person to point at a document`() {
        assertEquals(
            CaptureGuidance.SEARCHING,
            analyzer().assess(CaptureQuality(documentDetected = false)),
        )
    }

    @Test
    fun `a document that fills too little of the frame asks for closer`() {
        assertEquals(
            CaptureGuidance.MOVE_CLOSER,
            analyzer().assess(framedDocument().copy(fillRatio = 0.4)),
        )
    }

    @Test
    fun `a document with the wrong shape asks to be fitted in the frame`() {
        assertEquals(
            CaptureGuidance.FIT_DOCUMENT_IN_FRAME,
            analyzer().assess(framedDocument().copy(aspectRatio = 2.6)),
        )
    }

    @Test
    fun `a reflective document asks for less glare`() {
        assertEquals(
            CaptureGuidance.REDUCE_GLARE,
            analyzer().assess(framedDocument().copy(glareRatio = 0.3)),
        )
    }

    @Test
    fun `a blurred document asks the person to hold steady`() {
        assertEquals(
            CaptureGuidance.HOLD_STEADY,
            analyzer().assess(framedDocument().copy(sharpness = 10.0)),
        )
    }

    @Test
    fun `a good frame fails no gate`() {
        assertNull(analyzer().assess(framedDocument()))
    }

    @Test
    fun `the gates are reported in order`() {
        // Everything is wrong at once. Reporting glare on a document that is not
        // in frame yet would send the person chasing the wrong problem.
        val hopeless = CaptureQuality(
            documentDetected = false,
            fillRatio = 0.1,
            aspectRatio = 9.0,
            sharpness = 0.0,
            glareRatio = 1.0,
        )

        assertEquals(CaptureGuidance.SEARCHING, analyzer().assess(hopeless))
        assertEquals(
            CaptureGuidance.MOVE_CLOSER,
            analyzer().assess(hopeless.copy(documentDetected = true)),
        )
    }

    @Test
    fun `a passport is measured against its own aspect`() {
        val passport = analyzer(DocumentType.PASSPORT)

        assertNull(passport.assess(framedDocument().copy(aspectRatio = 1.42)))
        assertEquals(
            CaptureGuidance.FIT_DOCUMENT_IN_FRAME,
            passport.assess(framedDocument().copy(aspectRatio = 1.9)),
        )
    }

    @Test
    fun `an unknown type accepts either shape`() {
        val auto = analyzer(DocumentType.AUTO)

        assertNull(auto.assess(framedDocument().copy(aspectRatio = 1.42)))
        assertNull(auto.assess(framedDocument().copy(aspectRatio = 1.586)))
    }

    @Test
    fun `capture waits for the streak to build`() {
        val analyzer = analyzer()

        assertIs<CaptureDecision.Guide>(analyzer.evaluate(framedDocument()))
        assertIs<CaptureDecision.Guide>(analyzer.evaluate(framedDocument()))
        assertIs<CaptureDecision.Capture>(analyzer.evaluate(framedDocument()))
    }

    @Test
    fun `one bad frame sends the streak back to nothing`() {
        val analyzer = analyzer()
        repeat(2) { analyzer.evaluate(framedDocument()) }

        analyzer.evaluate(emptyReading())

        assertIs<CaptureDecision.Guide>(analyzer.evaluate(framedDocument()))
        assertIs<CaptureDecision.Guide>(analyzer.evaluate(framedDocument()))
        assertIs<CaptureDecision.Capture>(analyzer.evaluate(framedDocument()))
    }

    @Test
    fun `resetting clears the streak and the remembered centre`() {
        val analyzer = analyzer()
        repeat(2) { analyzer.evaluate(framedDocument()) }

        analyzer.reset()

        assertIs<CaptureDecision.Guide>(analyzer.evaluate(framedDocument()))
        assertIs<CaptureDecision.Guide>(analyzer.evaluate(framedDocument()))
        assertIs<CaptureDecision.Capture>(analyzer.evaluate(framedDocument()))
    }

    @Test
    fun `a document being slid across the desk never locks`() {
        val analyzer = analyzer()

        // Every gate passes on every frame; only the movement gives it away.
        val decisions = (0 until 6).map { step ->
            analyzer.evaluate(framedDocument(center = Offset(0.3 + step * 0.05, 0.5)))
        }

        decisions.forEach { assertIs<CaptureDecision.Guide>(it) }
    }

    @Test
    fun `a hand that shakes a little still locks`() {
        val analyzer = analyzer()

        analyzer.evaluate(framedDocument(center = Offset(0.500, 0.500)))
        analyzer.evaluate(framedDocument(center = Offset(0.505, 0.500)))

        assertIs<CaptureDecision.Capture>(
            analyzer.evaluate(framedDocument(center = Offset(0.503, 0.502))),
        )
    }

    @Test
    fun `an unknown centre skips the movement check rather than failing it`() {
        val analyzer = analyzer()

        assertIs<CaptureDecision.Guide>(analyzer.evaluate(framedDocument(center = null)))
        assertIs<CaptureDecision.Guide>(analyzer.evaluate(framedDocument(center = null)))
        assertIs<CaptureDecision.Capture>(analyzer.evaluate(framedDocument(center = null)))
    }

    private fun emptyReading() = CaptureQuality(documentDetected = false)
}
