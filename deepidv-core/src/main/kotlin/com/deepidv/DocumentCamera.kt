package com.deepidv

/**
 * Which camera the document-capture step opens.
 *
 * A `when` over this should carry an `else` branch: more cameras may be added.
 */
enum class DocumentCamera {
    /** The rear camera — the user points the device at the document. */
    BACK,

    /**
     * The front camera (default) — for fixed kiosks / stands where the user holds
     * the document up to the screen. Stills are captured un-mirrored so OCR sees
     * the document as printed.
     */
    FRONT,
}
