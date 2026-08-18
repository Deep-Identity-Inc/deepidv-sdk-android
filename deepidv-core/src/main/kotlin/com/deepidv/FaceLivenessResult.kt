package com.deepidv

/**
 * The verdict of a face liveness check.
 *
 * [passed] is computed by the server, never here. The threshold the server
 * compared against is its own — the default, or the one the caller asked for —
 * and recomputing the comparison on the device would only invite the two to
 * disagree.
 *
 * A check that completed and decided the face was not live is a *successful*
 * check with `passed == false`. It is not an error, and nothing in the SDK
 * reports it as one.
 */
data class FaceLivenessResult(
    /** Where the session got to. */
    val status: Status,
    /**
     * How confident the check is, on a **0–100** scale.
     *
     * Absent until the session resolves, and possibly absent even then when the
     * session failed before it produced a score.
     */
    val confidence: Double?,
    /** Whether the check cleared the threshold. Decided by the server. */
    val passed: Boolean,
) {

    /** The states a liveness session can report. */
    enum class Status {
        /** The challenge ran to completion and produced a verdict. */
        SUCCEEDED,

        /** Still running, or the server has yet to hear otherwise. */
        IN_PROGRESS,

        /** The challenge did not complete — expired, or abandoned. */
        FAILED,
    }
}
