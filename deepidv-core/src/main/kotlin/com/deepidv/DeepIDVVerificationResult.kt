package com.deepidv

/**
 * What the guided verification flow hands back when it finishes.
 *
 * Each further check the flow grows arrives as a new nullable property here
 * rather than as a change to the type the host already destructures, so a caller
 * written against an earlier version keeps compiling.
 */
data class DeepIDVVerificationResult(
    /** The document and face verdict the flow collected. */
    val identity: IdentityVerifyResult,
    /**
     * The liveness verdict, or `null` when the flow was asked to skip that step.
     *
     * Present and `passed == false` means the check ran, decided against, and
     * the person chose to carry on anyway — the flow does not treat that as a
     * failure, and neither should a caller without deciding to.
     */
    val liveness: FaceLivenessResult? = null,
)
