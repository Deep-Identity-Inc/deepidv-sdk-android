package com.deepidv.ui.capture

import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.ui.capture.document.CaptureDecision
import com.deepidv.ui.capture.document.DocumentCaptureAnalyzer
import com.deepidv.ui.capture.document.SyntheticDocumentEvaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

class FakeCameraControllerTest {

    private val evaluator = SyntheticDocumentEvaluator()

    @Test
    fun `a scripted stream drives the analyzer to a capture`() = runTest {
        val controller = FakeCameraController.ofQualities(List(4) { framedDocument() })
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)

        val decisions = controller.frames.toList().map { frame ->
            analyzer.evaluate(evaluator.quality(frame, DocumentType.ID_CARD, wholeFrameGuide))
        }

        assertIs<CaptureDecision.Capture>(decisions.last())
    }

    @Test
    fun `a stream that never settles never reaches a capture`() = runTest {
        val controller = FakeCameraController.ofQualities(List(20) { emptyFrame })
        val analyzer = DocumentCaptureAnalyzer(DocumentType.ID_CARD)

        val decisions = controller.frames.toList().map { frame ->
            analyzer.evaluate(evaluator.quality(frame, DocumentType.ID_CARD, wholeFrameGuide))
        }

        assertTrue(decisions.all { it is CaptureDecision.Guide })
    }

    @Test
    fun `frames arrive in the order they were scripted`() = runTest {
        val controller = FakeCameraController.ofFrames(frameCount = 3)

        assertEquals(listOf(0, 1, 2), controller.frames.toList().map { it.index })
    }

    @Test
    fun `a still comes from the nominated frame`() = runTest {
        val controller = FakeCameraController.ofFrames(frameCount = 5, stillIndex = 2)

        assertEquals(2, controller.captureStill().index)
    }

    @Test
    fun `a still defaults to the last frame in the script`() = runTest {
        val controller = FakeCameraController.ofFrames(frameCount = 5)

        assertEquals(4, controller.captureStill().index)
    }

    @Test
    fun `a still outside the script fails rather than returning nothing`() = runTest {
        val controller = FakeCameraController.ofFrames(frameCount = 2, stillIndex = 9)

        val error = assertFailsWith<DeepIDVException> { controller.captureStill() }

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, error.kind)
    }

    @Test
    fun `starting and stopping are both recorded`() = runTest {
        val controller = FakeCameraController.ofFrames(frameCount = 1)

        controller.start()
        controller.stop()

        assertTrue(controller.started)
        assertTrue(controller.stopped)
    }
}
