package com.deepidv

/** Why a workflow run ended without reaching submission. */
data class WorkflowSessionFailure(
    /** Why the run ended. Unknown server codes decode as-is. */
    val code: Code,
    /** The step that ended the run, when known. */
    val stepId: WorkflowStepId?,
    /** That step's last failure, when it had one. */
    val failure: WorkflowFailure?,
) {

    /**
     * A server-defined run-ending code. Open set: compare against the constants,
     * and expect values this SDK version does not know.
     */
    @JvmInline
    value class Code(val value: String) {
        companion object {
            val ATTEMPTS_EXHAUSTED: Code = Code("ATTEMPTS_EXHAUSTED")
            val STEP_BLOCKED: Code = Code("STEP_BLOCKED")
            val SESSION_EXPIRED: Code = Code("SESSION_EXPIRED")
        }
    }
}
