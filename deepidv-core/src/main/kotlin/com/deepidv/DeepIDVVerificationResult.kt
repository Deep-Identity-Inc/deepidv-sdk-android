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
     * The anti-cheat face check the flow ran on the selfie, or `null` when the
     * flow was not asked to run one.
     */
    val antiCheat: AntiCheatResult? = null,
)
