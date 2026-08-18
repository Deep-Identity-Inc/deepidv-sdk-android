package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.ui.capture.CameraFrame

/**
 * Measures a frame against the on-screen guide.
 *
 * The single point where pixels become numbers. Everything downstream — the
 * analyzer, the capture model, the overlay — speaks only [CaptureQuality], so
 * swapping the hand-rolled implementation for a detection model is a new class
 * and one changed default, with nothing else to touch.
 */
internal fun interface DocumentFrameEvaluator {
    fun quality(frame: CameraFrame, type: DocumentType, guide: GuideRect): CaptureQuality
}

/**
 * Reads the quality straight off the frame instead of measuring it.
 *
 * Lets a test hand a capture model an exact sequence of readings — three good
 * frames then a bad one — which is the only practical way to assert on gate
 * ordering and streak behaviour.
 */
internal class SyntheticDocumentEvaluator : DocumentFrameEvaluator {
    override fun quality(
        frame: CameraFrame,
        type: DocumentType,
        guide: GuideRect,
    ): CaptureQuality = frame.syntheticQuality ?: CaptureQuality(documentDetected = false)
}
