package com.deepidv.ui.capture.selfie

import com.deepidv.ui.capture.framedFace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SelfieCaptureAnalyzerTest {

    private fun analyzer(tunables: SelfieCaptureTunables = SelfieCaptureTunables()) =
        SelfieCaptureAnalyzer(tunables)

    @Test
    fun `an empty frame asks the person to look at the camera`() {
        assertEquals(SelfieGuidance.NO_FACE, analyzer().assess(FaceQuality(faceCount = 0)))
    }

    @Test
    fun `a crowd asks for one face`() {
        assertEquals(
            SelfieGuidance.MULTIPLE_FACES,
            analyzer().assess(framedFace().copy(faceCount = 2)),
        )
    }

    @Test
    fun `a distant face asks for closer`() {
        assertEquals(
            SelfieGuidance.MOVE_CLOSER,
            analyzer().assess(framedFace().copy(faceWidthRatio = 0.1)),
        )
    }

    @Test
    fun `an off-centre face asks to be centred`() {
        assertEquals(
            SelfieGuidance.CENTER_FACE,
            analyzer().assess(framedFace().copy(centerOffset = 0.5)),
        )
    }

    @Test
    fun `a good frame fails no gate`() {
        assertNull(analyzer().assess(framedFace()))
    }

    @Test
    fun `the gates are reported in order`() {
        // Nobody in frame is reported as such, even though the size and position
        // of the face that is not there would also fail.
        val hopeless = FaceQuality(faceCount = 0, faceWidthRatio = 0.0, centerOffset = 1.0)

        assertEquals(SelfieGuidance.NO_FACE, analyzer().assess(hopeless))
        assertEquals(
            SelfieGuidance.MULTIPLE_FACES,
            analyzer().assess(hopeless.copy(faceCount = 3)),
        )
    }

    @Test
    fun `capture waits for the streak to build`() {
        val analyzer = analyzer()

        repeat(5) { assertIs<SelfieCaptureDecision.Guide>(analyzer.evaluate(framedFace())) }
        assertIs<SelfieCaptureDecision.Capture>(analyzer.evaluate(framedFace()))
    }

    @Test
    fun `one bad frame sends the streak back to nothing`() {
        val analyzer = analyzer()
        repeat(5) { analyzer.evaluate(framedFace()) }

        analyzer.evaluate(FaceQuality(faceCount = 0))

        repeat(5) { assertIs<SelfieCaptureDecision.Guide>(analyzer.evaluate(framedFace())) }
        assertIs<SelfieCaptureDecision.Capture>(analyzer.evaluate(framedFace()))
    }

    @Test
    fun `resetting clears the streak`() {
        val analyzer = analyzer()
        repeat(5) { analyzer.evaluate(framedFace()) }

        analyzer.reset()

        assertIs<SelfieCaptureDecision.Guide>(analyzer.evaluate(framedFace()))
    }
}
