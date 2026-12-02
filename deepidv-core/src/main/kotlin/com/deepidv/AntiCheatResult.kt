package com.deepidv

/**
 * The outcome of the iGaming anti-cheat face check: face dedup and
 * self-exclusion.
 *
 * The endpoint is **fail-soft**. Bad input, a terminal session, a workflow
 * without the `anti-cheat` step, or a server error all come back as a normal
 * success with [Verdict.Unavailable] and [Action.Allow], never as an error. The
 * only hard failure is a missing session, which surfaces as
 * [DeepIDVException.Kind.NOT_FOUND].
 *
 * The server redacts the match details (matched session, similarity, face id),
 * so this carries only the two wire fields. Both decode leniently: a value this
 * SDK version does not know folds into `Unknown(raw)` instead of failing.
 */
data class AntiCheatResult(
    /** The dedup / self-exclusion verdict. */
    val verdict: Verdict,
    /** The action the workflow's policy chose for the verdict. */
    val action: Action,
) {

    /**
     * The dedup / self-exclusion verdict. Wire values are uppercase:
     * `DUPLICATE`, `UNIQUE`, `UNAVAILABLE`, `SELF_EXCLUSION`.
     */
    sealed interface Verdict {
        /** The face matches one already enrolled on another session. */
        data object Duplicate : Verdict

        /** First sighting: this call enrolled the face. */
        data object Unique : Verdict

        /** The check could not run (the fail-soft path); treat it as a pass-through. */
        data object Unavailable : Verdict

        /** The face, or the identity linked to it, is on the self-exclusion registry. */
        data object SelfExclusion : Verdict

        /** A wire value this SDK version does not know yet. */
        data class Unknown(val raw: String) : Verdict
    }

    /**
     * The workflow policy's action. Wire values are lowercase: `allow`, `flag`,
     * `manual-review`, `block`. [Block] means the server has already marked the
     * session FAILED.
     */
    sealed interface Action {
        data object Allow : Action

        data object Flag : Action

        data object ManualReview : Action

        data object Block : Action

        /** A wire value this SDK version does not know yet. */
        data class Unknown(val raw: String) : Action
    }

    /**
     * Whether the face was recognised: a [Verdict.Duplicate] or
     * [Verdict.SelfExclusion] verdict. The SDK reports; the host decides, unless
     * the action is [Action.Block], which the server has already enforced.
     */
    val isDuplicate: Boolean
        get() = verdict == Verdict.Duplicate || verdict == Verdict.SelfExclusion

    /** Whether the action is [Action.Block]: the session is already FAILED server-side. */
    val isBlocked: Boolean
        get() = action == Action.Block
}
