package com.deepidv

/**
 * The kind of a workflow step, as the server names it.
 *
 * A value class over the raw string rather than an enum, because the set is
 * open: the backend can add a step type at any time, and an SDK that failed to
 * decode a workflow containing one it has never heard of would break every host
 * on the next deploy. Anything the SDK cannot run is still readable, still
 * reportable, and simply has no capture UI behind it.
 *
 * Values are canonical UPPER_SNAKE in both directions — the server always echoes
 * them that way, and the SDK always sends them that way.
 */
@JvmInline
value class WorkflowStepId(val value: String) {
    companion object {
        /** Capture identity documents and a selfie, then submit them together. */
        val ID_VERIFICATION: WorkflowStepId = WorkflowStepId("ID_VERIFICATION")

        /** Run the streaming liveness challenge. */
        val FACE_LIVENESS: WorkflowStepId = WorkflowStepId("FACE_LIVENESS")
    }
}

/**
 * Where a single step stands.
 *
 * Closed, unlike [WorkflowStepId] and [SessionStatus]: the progression itself is
 * fixed by the contract, so a value outside this set is a malformed response
 * rather than a feature the SDK has yet to learn about.
 */
enum class WorkflowStepStatus {
    /** Not started. */
    PENDING,

    /** Started, and not yet resolved either way. */
    IN_PROGRESS,

    /** Passed. */
    COMPLETED,

    /** Failed for good — the attempt budget is spent. */
    FAILED,

    /** Not required for this run. */
    SKIPPED,
}

/** How far a session's run has got, independently of its verification verdict. */
enum class SessionProgress {
    /** Created, never started. */
    PENDING,

    /** Running. */
    STARTED,

    /** Every step has resolved. */
    COMPLETED,
}

/**
 * A session's overall status.
 *
 * Open like [WorkflowStepId], for the same reason: the lifecycle grows
 * downstream of the capture client, and an unfamiliar status must never turn a
 * readable response into a decode failure.
 */
@JvmInline
value class SessionStatus(val value: String) {
    companion object {
        /** Created; the run has not begun. */
        val PENDING: SessionStatus = SessionStatus("PENDING")

        /** The run is underway. */
        val STARTED: SessionStatus = SessionStatus("STARTED")

        /** Every step is in and the verdict is resolving downstream. */
        val SUBMITTED: SessionStatus = SessionStatus("SUBMITTED")

        /** The run ended without a submission — the attempt budget ran out. */
        val FAILED: SessionStatus = SessionStatus("FAILED")

        /** The run finished. */
        val COMPLETED: SessionStatus = SessionStatus("COMPLETED")

        /** The applicant was verified. The server stores this as `AUTO_APPROVE`. */
        val VERIFIED: SessionStatus = SessionStatus("VERIFIED")

        /** The applicant was rejected. The server stores this as `DECLINED`. */
        val REJECTED: SessionStatus = SessionStatus("REJECTED")

        /** The session outlived its window before it was finished. */
        val EXPIRED: SessionStatus = SessionStatus("EXPIRED")
    }
}
