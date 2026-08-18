package com.deepidv.ui.workflow.steps

import com.deepidv.DocumentType

/**
 * One document a workflow accepts, in both vocabularies at once.
 *
 * A workflow's catalogue speaks its own language — kebab-cased, sometimes with a
 * region on the end — while the capture UI works in [DocumentType]. Rather than
 * teach one about the other, an option carries both: [documentType] drives the
 * picker and the camera, and [wireValue] is what goes back to the server.
 *
 * [wireValue] is the server's own string wherever possible, because a value the
 * workflow was configured with is a value the workflow will accept, and
 * normalising it on the way out could only ever turn an accepted document into a
 * rejected one.
 */
internal data class WorkflowDocumentTypeOption(
    val documentType: DocumentType,
    val wireValue: String,
) {

    companion object {

        /**
         * Turns a workflow's accepted values into pickable options.
         *
         * Anything with no capture UI behind it is dropped rather than offered
         * and then failed on: a person who picks a document the SDK cannot
         * photograph has been sent down a dead end. Two values that land on the
         * same [DocumentType] collapse to one — the first wins, so the workflow's
         * own ordering survives.
         */
        fun options(wireValues: List<String>): List<WorkflowDocumentTypeOption> {
            val seen = mutableSetOf<DocumentType>()
            return wireValues.mapNotNull { option(it) }.filter { seen.add(it.documentType) }
        }

        /** Case, padding and separator style are all noise; the family is not. */
        fun normalized(value: String): String = value.trim().lowercase().replace('_', '-')

        private fun option(rawValue: String): WorkflowDocumentTypeOption? {
            val normalized = normalized(rawValue)

            // An exact family keeps the server's own spelling, whatever it was.
            family(normalized)?.let { return WorkflowDocumentTypeOption(it, rawValue) }

            // A region-suffixed value is captured as its family, and submitted as
            // the family's own value: the region is the workflow's business, and
            // the SDK has no way to know which suffixes it will honour.
            val stripped = withoutRegionSuffix(normalized) ?: return null
            return when (family(stripped)) {
                DocumentType.PASSPORT -> WorkflowDocumentTypeOption(DocumentType.PASSPORT, "passport")
                DocumentType.DRIVERS_LICENSE ->
                    WorkflowDocumentTypeOption(DocumentType.DRIVERS_LICENSE, "drivers-license")

                else -> null
            }
        }

        /**
         * The document family a normalised value names.
         *
         * [DocumentType.AUTO] is never produced: a picker selection feeds straight
         * into a camera flow that needs a definite side count.
         */
        private fun family(normalized: String): DocumentType? = when (normalized) {
            "passport" -> DocumentType.PASSPORT
            "drivers-license", "driver-license", "driving-license" -> DocumentType.DRIVERS_LICENSE
            "id-card", "identity-card", "identification-card", "national-id" -> DocumentType.ID_CARD
            else -> null
        }

        /** Drops a trailing two-letter region, e.g. `passport-us` down to `passport`. */
        private fun withoutRegionSuffix(normalized: String): String? {
            val separator = normalized.lastIndexOf('-')
            if (separator <= 0) return null
            val suffix = normalized.substring(separator + 1)
            if (suffix.length != 2 || !suffix.all { it in 'a'..'z' }) return null
            return normalized.substring(0, separator)
        }
    }
}
