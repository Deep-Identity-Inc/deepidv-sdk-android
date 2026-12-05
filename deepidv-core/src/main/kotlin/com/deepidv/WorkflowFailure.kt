package com.deepidv

/**
 * Why a workflow step attempt failed, as classified by the server.
 *
 * Present on a step whenever its most recent attempt failed a check — both while
 * the step can still be retried and once it has failed for good. Use [category]
 * and [userAction] for decisions (they are small and stable); use [code] when you
 * need the specific cause. [message] is for logs, not for display to applicants.
 *
 * Decoded leniently, so a value this SDK version does not know can never fail the
 * response it arrives in: an unknown category becomes [Category.OTHER], an unknown
 * action becomes [UserAction.RETRY_STEP] (or [UserAction.NONE] when the step can
 * no longer be retried), an unknown slot becomes `null`, and an unknown code is
 * kept as sent.
 */
data class WorkflowFailure(
    /** The specific cause. Unknown server codes decode as-is. */
    val code: Code,
    /** Coarse grouping of [code]. */
    val category: Category,
    /** What the applicant should do next. */
    val userAction: UserAction,
    /**
     * Whether the step can still be submitted again. `false` once the step has
     * failed for good (attempt budget exhausted).
     */
    val isRetryable: Boolean,
    /** The document the failure is attributed to, when it is document-specific. */
    val slot: WorkflowDocumentSlot? = null,
    /** Developer-facing English description from the server. Never shown to applicants. */
    val message: String,
) {

    /**
     * A server-defined failure code. Open set: compare against the constants, and
     * expect values this SDK version does not know.
     */
    @JvmInline
    value class Code(val value: String) {
        companion object {
            val ID_FACE_NOT_DETECTED: Code = Code("ID_FACE_NOT_DETECTED")
            val ID_TEXT_NOT_READABLE: Code = Code("ID_TEXT_NOT_READABLE")
            val DOCUMENT_TYPE_NOT_ACCEPTED: Code = Code("DOCUMENT_TYPE_NOT_ACCEPTED")
            val DOCUMENT_TYPE_UNRECOGNIZED: Code = Code("DOCUMENT_TYPE_UNRECOGNIZED")
            val DOCUMENT_TYPE_LOW_CONFIDENCE: Code = Code("DOCUMENT_TYPE_LOW_CONFIDENCE")
            val SELFIE_FACE_NOT_DETECTED: Code = Code("SELFIE_FACE_NOT_DETECTED")
            val SELFIE_MULTIPLE_FACES: Code = Code("SELFIE_MULTIPLE_FACES")
            val SELFIE_ID_FACE_MISMATCH: Code = Code("SELFIE_ID_FACE_MISMATCH")
            val LIVENESS_ID_MISMATCH: Code = Code("LIVENESS_ID_MISMATCH")
            val LIVENESS_FAILED: Code = Code("LIVENESS_FAILED")

            /** What a missing or unreadable `code` decodes as. */
            val UNKNOWN: Code = Code("UNKNOWN")
        }
    }

    /**
     * Coarse grouping of failure codes.
     *
     * The server's `RISK` and `COMPLIANCE` categories are deliberately absent and
     * read as [OTHER], as on iOS. Members are added in minor releases, so a `when`
     * over this should carry an `else` branch.
     */
    enum class Category { DOCUMENT, SELFIE, FACE_MATCH, LIVENESS, OTHER }

    /**
     * The remedy for the failure. Whether a retry is still allowed is
     * [isRetryable].
     *
     * Members are added in minor releases, so a `when` over this should carry an
     * `else` branch.
     */
    enum class UserAction {
        RETAKE_DOCUMENT,
        USE_DIFFERENT_DOCUMENT,
        RETAKE_SELFIE,
        RETRY_LIVENESS,
        RETRY_STEP,
        NONE,
    }
}

/**
 * A document position within an ID-verification step.
 *
 * Members are added in minor releases, so a `when` over this should carry an
 * `else` branch.
 */
enum class WorkflowDocumentSlot { PRIMARY, SECONDARY, TERTIARY }
