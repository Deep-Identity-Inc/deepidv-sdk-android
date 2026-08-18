package com.deepidv

/**
 * What the guided verification flow hands back when it finishes.
 *
 * A wrapper around a single field today, which is the point: the flow will grow
 * further checks, and each one arrives as a new nullable property here rather
 * than as a change to the type the host already destructures.
 */
data class DeepIDVVerificationResult(
    /** The document and face verdict the flow collected. */
    val identity: IdentityVerifyResult,
)
