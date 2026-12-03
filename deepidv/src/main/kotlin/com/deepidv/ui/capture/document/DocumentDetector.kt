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
 */
internal fun interface DocumentDetector {
    fun detect(plane: LumaPlane): DocumentDetection?
}
