package com.deepidv.ui.capture.document

import com.deepidv.DocumentType
import com.deepidv.ui.capture.CameraFrame
import com.deepidv.ui.capture.LumaPlane
import kotlin.math.max
import kotlin.math.min

/**
 * Measures a frame by finding the document in it — the port of iOS's
 * `VisionDocumentFrameEvaluator`, with [detector] standing in for Vision.
 *
 * Fill is the box's share of the frame's width, aspect is the box's long side
 * over its short side in pixels, and focus and glare are read inside the box.
 */
internal class DetectorDocumentEvaluator(
    private val detector: DocumentDetector = GradientProjectionDetector(),
    /** The debug log; the detector describes a frame to it only while it is [CaptureDiagnostics.armed]. */
    private val diagnostics: CaptureDiagnostics? = null,
) : DocumentFrameEvaluator {

    override fun quality(frame: CameraFrame, type: DocumentType): CaptureQuality {
        val plane = frame.luma ?: return NOT_DETECTED
        val described = if (diagnostics?.armed == true) diagnostics.detector else null
        val detection = detector.detect(plane, DocumentCaptureAnalyzer.aspectTargets(type), described)
            ?: return NOT_DETECTED
        return measure(plane, detection.box, detection.isPortrait)
    }

    companion object {
        private val NOT_DETECTED = CaptureQuality(documentDetected = false)

        /**
         * The reading of a document found at [box] in [plane]: fill is the box's
         * share of the width, aspect its long side over its short side in pixels,
         * and focus and glare are read off [plane] inside it. Also how the capture
         * model measures a frame on the classifier's box.
         */
        fun measure(plane: LumaPlane, box: NormRect, isPortrait: Boolean): CaptureQuality {
            val widthPx = box.width * plane.width
            val heightPx = box.height * plane.height
            val stride = LumaMetrics.stride(plane, box)
            return CaptureQuality(
                documentDetected = true,
                fillRatio = box.width,
                aspectRatio = if (widthPx > 0 && heightPx > 0) max(widthPx, heightPx) / min(widthPx, heightPx) else 0.0,
                sharpness = LumaMetrics.sharpness(plane, box, stride),
                glareRatio = LumaMetrics.glare(plane, box, stride),
                center = Offset(box.centerX, box.centerY),
                boundingBox = box,
                isPortrait = isPortrait,
            )
        }

        /**
         * [measure] on a box with no detector's word on how the card is held: it
         * is held sideways when the box is taller than wide in [plane]'s pixels.
         */
        fun measure(plane: LumaPlane, box: NormRect): CaptureQuality =
            measure(plane, box, isPortrait = box.height * plane.height > box.width * plane.width)
    }
}
