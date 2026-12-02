package com.deepidv

// Re-verification models. Not part of the supported surface: they cross only
// from the re-verification service into the re-verify screen's flow, which lives
// in a different Gradle module. `liveness/start` and `liveness/upload-url` reuse
// CustomLivenessSession and LivenessUploadUrls as they are.

/** An opened re-verification, as `POST /v1/re-verifications` returns it. */
@InternalDeepIDVApi
data class ReVerificationSession(
    /** The server's id for this re-verification. */
    val reVerificationId: String,
    /** The workflow it runs against. */
    val workflowId: String,
    /** Always `"PENDING"` on create. */
    val status: String,
    /** ISO 8601, kept verbatim. */
    val expiresAt: String,
    /** The liveness challenge this re-verification runs. */
    val livenessChallengeType: ChallengeType,
)

/**
 * The re-verification decision. The server's set is closed, so an unknown value
 * is a contract change and fails to decode rather than falling back.
 *
 * A `when` over this should carry an `else` branch.
 */
@InternalDeepIDVApi
enum class ReVerifyDecision(
    /** The exact string the server sends for this decision. */
    val wireValue: String,
) {
    VERIFIED("verified"),
    RETRY("retry"),
    RETRY_LIVENESS("retry_liveness"),
    FAILED("failed"),
}

/** Attempt counters, built from the flat `failed_attempts` / `max_attempts`. */
@InternalDeepIDVApi
data class ReVerifyAttempts(
    val failed: Int,
    val max: Int,
)

/**
 * What `liveness/complete` returns: the decision, or the stored decision replayed
 * on a re-verification that has already ended.
 */
@InternalDeepIDVApi
data class ReVerifyOutcome(
    val decision: ReVerifyDecision,
    val attempts: ReVerifyAttempts,
    /** The server sends only `SUCCEEDED` or `FAILED` here. */
    val livenessStatus: FaceLivenessResult.Status,
    /** `null` when the capture was never scored. */
    val livenessConfidence: Double?,
    /** Present on [ReVerifyDecision.VERIFIED] only. */
    val userId: String? = null,
    /** Present on [ReVerifyDecision.VERIFIED] only. */
    val originalSessionId: String? = null,
) {
    /** Attempts left, never below zero. */
    val attemptsRemaining: Int get() = maxOf(0, attempts.max - attempts.failed)
}
