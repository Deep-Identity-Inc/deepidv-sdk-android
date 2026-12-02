package com.deepidv.internal.models.reverification

import com.deepidv.ChallengeType
import com.deepidv.CustomLivenessSession
import com.deepidv.DeepIDVException
import com.deepidv.ReVerificationSession
import com.deepidv.ReVerifyAttempts
import com.deepidv.ReVerifyDecision
import com.deepidv.ReVerifyOutcome
import com.deepidv.internal.models.liveness.ChallengeScriptWire
import com.deepidv.internal.models.liveness.LivenessResultWire
import com.deepidv.internal.models.liveness.toScript
import com.deepidv.internal.models.liveness.toStatus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What `POST /v1/re-verifications` answers with. The challenge type is nested
 * under a required `liveness`; it is read as a string and mapped by hand so an
 * unknown value fails as a typed API error that names it.
 */
@Serializable
internal data class ReVerificationSessionWire(
    @SerialName("re_verification_id") val reVerificationId: String,
    @SerialName("workflow_id") val workflowId: String,
    val status: String,
    @SerialName("expires_at") val expiresAt: String,
    val liveness: ReVerificationLivenessWire,
)

@Serializable
internal data class ReVerificationLivenessWire(
    @SerialName("challenge_type") val challengeType: String,
)

/**
 * What `liveness/start` answers with: the bare `{liveness_session_id, script}`,
 * with no envelope. Unlike the workflow step's start, [script] is required, so a
 * missing script is a decode failure.
 */
@Serializable
internal data class ReVerificationStartWire(
    @SerialName("liveness_session_id") val id: String,
    val script: ChallengeScriptWire,
)

/**
 * What `liveness/complete` answers with. The counters and `liveness.status` are
 * required. [DecisionWire] is closed: the server's set is closed, so an unknown
 * value is a contract change and fails to decode.
 */
@Serializable
internal data class ReVerifyOutcomeWire(
    val decision: DecisionWire,
    @SerialName("failed_attempts") val failedAttempts: Int,
    @SerialName("max_attempts") val maxAttempts: Int,
    val liveness: ReVerifyLivenessWire,
    @SerialName("user_id") val userId: String? = null,
    @SerialName("original_session_id") val originalSessionId: String? = null,
) {

    @Serializable
    internal enum class DecisionWire {
        @SerialName("verified")
        VERIFIED,

        @SerialName("retry")
        RETRY,

        @SerialName("retry_liveness")
        RETRY_LIVENESS,

        @SerialName("failed")
        FAILED,
    }
}

@Serializable
internal data class ReVerifyLivenessWire(
    val status: LivenessResultWire.StatusWire,
    val confidence: Double? = null,
)

/** The body of `POST /v1/re-verifications`. v1 never sends `device_fingerprint`. */
@Serializable
internal data class CreateReVerificationBody(
    @SerialName("workflow_id") val workflowId: String,
    val email: String,
)

/**
 * The body of `liveness/upload-url`. No `action`, unlike the workflow step.
 * [clipMimeType] is omitted when `null`, which the strict server schema needs.
 */
@Serializable
internal data class ReVerificationUploadUrlBody(
    @SerialName("frame_count") val frameCount: Int,
    @SerialName("clip_mime_type") val clipMimeType: String? = null,
)

internal fun ReVerificationSessionWire.toSession(): ReVerificationSession = ReVerificationSession(
    reVerificationId = reVerificationId,
    workflowId = workflowId,
    status = status,
    expiresAt = expiresAt,
    livenessChallengeType = ChallengeType.entries.firstOrNull { it.wireValue == liveness.challengeType }
        ?: throw DeepIDVException.api("Unknown challenge type '${liveness.challengeType}' in response."),
)

internal fun ReVerificationStartWire.toSession(): CustomLivenessSession = CustomLivenessSession(
    livenessSessionId = id,
    script = script.toScript(),
)

internal fun ReVerifyOutcomeWire.toOutcome(): ReVerifyOutcome = ReVerifyOutcome(
    decision = when (decision) {
        ReVerifyOutcomeWire.DecisionWire.VERIFIED -> ReVerifyDecision.VERIFIED
        ReVerifyOutcomeWire.DecisionWire.RETRY -> ReVerifyDecision.RETRY
        ReVerifyOutcomeWire.DecisionWire.RETRY_LIVENESS -> ReVerifyDecision.RETRY_LIVENESS
        ReVerifyOutcomeWire.DecisionWire.FAILED -> ReVerifyDecision.FAILED
    },
    attempts = ReVerifyAttempts(failed = failedAttempts, max = maxAttempts),
    livenessStatus = liveness.status.toStatus(),
    livenessConfidence = liveness.confidence,
    userId = userId,
    originalSessionId = originalSessionId,
)
