package com.deepidv

/**
 * The business outcome of a re-verification run.
 *
 * Errors and user cancellation are never a case here: they are a
 * [DeepIDVException]. The SDK renders nothing once a result is delivered, so the
 * host shows its own screen for every outcome.
 *
 * Members are added in minor releases, so a `when` over this should carry an
 * `else` branch.
 */
sealed interface ReVerifyResult {

    /**
     * The applicant's face matched exactly one identity with an approved session
     * in your organization, under this workflow.
     */
    data class Verified(
        /** The re-verification this run created. */
        val reVerificationId: String,
        /** The approved session the applicant was re-verified against. */
        val originalSessionId: String,
        /** The user that original session belongs to. */
        val userId: String,
    ) : ReVerifyResult

    /**
     * The run ended without re-verifying the applicant. Terminal: starting again
     * opens a new re-verification.
     */
    data class Failed(
        /** Why the run ended. */
        val reason: FailureReason,
    ) : ReVerifyResult

    /**
     * Why a run ended in [Failed].
     *
     * Members are added in minor releases, so a `when` over this should carry an
     * `else` branch.
     */
    sealed interface FailureReason {

        /**
         * The applicant's face was recognised, but it can't be re-verified for
         * this workflow in your organization. Retrying can't change who the face
         * is, so this ends the run on the first occurrence. The face may also have
         * been recognised as a different user of your organization than the one
         * you named.
         *
         * When this happens on the **last** allowed attempt it is reported as
         * [AttemptsExhausted] instead.
         */
        data object NotReVerified : FailureReason

        /**
         * The attempt budget is spent. Usually nobody was recognised in any
         * attempt.
         *
         * The server doesn't say why an attempt failed, only how many failed out
         * of how many allowed. So a recognised-but-not-re-verifiable applicant
         * whose outcome lands on the final allowed attempt is also reported here
         * rather than as [NotReVerified]. Both are terminal.
         */
        data object AttemptsExhausted : FailureReason

        /**
         * Re-verification can't run for this workflow or API key. Never fixable
         * by the applicant, so no retry is offered.
         */
        data class NotEligible(
            /** What makes the run ineligible. */
            val reason: NotEligibleReason,
        ) : FailureReason

        /**
         * The re-verification expired, or had already ended, before a decision
         * was made. Start again to open a new one.
         */
        data object Expired : FailureReason
    }

    /**
     * Why re-verification can't run at all. Branch on it to choose your own copy:
     * the SDK never shows server strings.
     *
     * Members are added in minor releases, so a `when` over this should carry an
     * `else` branch.
     */
    enum class NotEligibleReason {
        /**
         * The workflow doesn't exist for this API key's organization, or
         * re-verification isn't available to the organization. The server answers
         * both the same way on purpose.
         */
        NOT_FOUND,

        /** The workflow is inactive, or re-verification is switched off on it. */
        DISABLED,

        /** The organization's balance can't cover the check. */
        INSUFFICIENT_BALANCE,

        /** This API key can't use re-verification (for example, a sandbox key). */
        NOT_AUTHORIZED,

        /**
         * No user with this email exists in your organization. The SDK never
         * creates one: check the email you passed.
         */
        USER_NOT_FOUND,

        /**
         * The user exists, but has no verified session under this workflow that
         * re-verification can match against. A session approved only moments ago
         * may also land here briefly while it is being prepared for matching.
         */
        NOT_PREVIOUSLY_VERIFIED,
    }
}
