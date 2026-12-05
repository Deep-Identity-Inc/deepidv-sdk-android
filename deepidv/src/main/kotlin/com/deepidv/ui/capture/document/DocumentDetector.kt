package com.deepidv.ui.capture.document

import com.deepidv.ui.capture.LumaPlane

/** A document found in a frame. */
internal data class DocumentDetection(
    /** The document's bounding box, normalised with a **top-left** origin. */
    val box: NormRect,
    /** Whether the document's long side runs up and down the frame: a card held sideways. */
    val isPortrait: Boolean,
    /** How sure the detector is, 0–1. */
    val confidence: Double,
)

/**
 * Finds the document in an upright luma plane — Android's stand-in for iOS's
 * Vision rectangle detection. `null` when there is no document to be found.
 *
 * [expectedAspects] are the long/short ratios the document may have (the
 * analyzer's `aspectTargets` for the picked type). When several rectangles are
 * found about equally well — a card on a sheet of paper, inside a drawn frame —
 * the one closest to them is the document. Empty means no preference.
 */
internal fun interface DocumentDetector {
    fun detect(plane: LumaPlane, expectedAspects: List<Double>): DocumentDetection?

    /**
     * [detect], also describing the search in [diagnostics] for the debug log
     * when given. Same result as [detect]; a detector with nothing to describe
     * leaves [diagnostics] as it is.
     */
    fun detect(plane: LumaPlane, expectedAspects: List<Double>, diagnostics: DetectorDiagnostics?): DocumentDetection? =
        detect(plane, expectedAspects)
}
