package com.deepidv

/**
 * The identity documents the API can read.
 *
 * The enum carries its own wire spelling rather than relying on `name`, because
 * the two disagree: [ID_CARD] goes out as `national_id`. Keeping the mapping on
 * the constant means a rename here can never silently change what is sent.
 *
 * [AUTO] lets the server decide. It is only useful on the headless methods —
 * capture UI has to know up front whether it is collecting one side or two, so
 * the picker offers the three concrete types instead.
 */
enum class DocumentType(internal val wireValue: String) {
    /** A passport booklet's photo page. */
    PASSPORT("passport"),

    /** A national identity card. */
    ID_CARD("national_id"),

    /** A driver's licence. */
    DRIVERS_LICENSE("drivers_license"),

    /** Let the server infer the document from the image. */
    AUTO("auto");

    /**
     * How many sides the capture UI must collect for this type.
     *
     * A passport carries everything on the photo page; cards and licences put
     * half the data on the reverse.
     */
    val captureMode: CaptureMode
        get() = if (this == PASSPORT) CaptureMode.FRONT_ONLY else CaptureMode.FRONT_AND_BACK

    companion object {
        /**
         * The types a person can choose from.
         *
         * [AUTO] is excluded on purpose: a picker selection feeds straight into
         * a camera flow that needs a definite side count.
         */
        val pickable: List<DocumentType> = listOf(PASSPORT, ID_CARD, DRIVERS_LICENSE)
    }
}

/** Whether a document capture collects one side or both. */
enum class CaptureMode {
    /** Only the front is captured — passports. */
    FRONT_ONLY,

    /** Front then back, in that order. */
    FRONT_AND_BACK,
}
