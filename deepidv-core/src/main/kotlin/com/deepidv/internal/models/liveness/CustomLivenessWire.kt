package com.deepidv.internal.models.liveness

import com.deepidv.ChallengeScript
import com.deepidv.ChallengeStep
import com.deepidv.ChallengeType
import com.deepidv.CustomLivenessSession
import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.LivenessUploadUrls
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The challenge script as the server sends it. Its keys are camelCase, unlike
 * the snake_case envelope around it, so nothing here needs a [SerialName].
 *
 * [challengeType] is read as a string and mapped by hand so an unknown value
 * fails as a typed API error that names it.
 */
@Serializable
internal data class ChallengeScriptWire(
    val challengeType: String,
    val durationMs: Int,
    val steps: List<ChallengeStepWire>,
)

@Serializable
internal data class ChallengeStepWire(
    val kind: String,
    val atMs: Int,
    val color: String? = null,
)

/**
 * What a liveness `start` answers with, under `liveness`. [script] is optional
 * so that a start without one is a clear error instead of a decode failure.
 */
@Serializable
internal data class CustomLivenessStartWire(
    @SerialName("liveness_session_id") val id: String,
    val script: ChallengeScriptWire? = null,
)

/** What a liveness `upload-url` answers with, under `liveness`. */
@Serializable
internal data class LivenessUploadUrlsWire(
    @SerialName("frame_upload_urls") val frameUploadUrls: List<String>,
    @SerialName("frame_keys") val frameKeys: List<String>,
    @SerialName("timeline_upload_url") val timelineUploadUrl: String,
    @SerialName("timeline_key") val timelineKey: String,
    @SerialName("clip_upload_url") val clipUploadUrl: String? = null,
    @SerialName("clip_key") val clipKey: String? = null,
)

/**
 * What a liveness `complete` answers with, under `liveness`.
 *
 * [confidence] is optional because a failed attempt carries none. [StatusWire]
 * is closed: a status the SDK has never heard of means the contract moved.
 */
@Serializable
internal data class LivenessResultWire(
    val status: StatusWire,
    val confidence: Double? = null,
    val passed: Boolean,
) {

    @Serializable
    internal enum class StatusWire {
        @SerialName("SUCCEEDED")
        SUCCEEDED,

        @SerialName("IN_PROGRESS")
        IN_PROGRESS,

        @SerialName("FAILED")
        FAILED,
    }
}

/** The step response spreads each action's payload under a top-level `liveness` key. */
@Serializable
internal data class LivenessEnvelopeWire<T>(val liveness: T)

/** The body of a `start` or `complete` call. */
@Serializable
internal data class LivenessActionBody(val action: String)

/**
 * The body of an `upload-url` call. [action] has no default on purpose: with
 * `encodeDefaults = false` a defaulted field would never reach the wire.
 * [clipMimeType] is omitted when `null`, which the strict server schema needs.
 */
@Serializable
internal data class LivenessUploadUrlBody(
    val action: String,
    @SerialName("frame_count") val frameCount: Int,
    @SerialName("clip_mime_type") val clipMimeType: String? = null,
)

internal fun ChallengeScriptWire.toScript(): ChallengeScript = ChallengeScript(
    challengeType = ChallengeType.entries.firstOrNull { it.wireValue == challengeType }
        ?: throw DeepIDVException.api("Unknown challenge type '$challengeType' in response."),
    durationMs = durationMs,
    steps = steps.map { ChallengeStep(kind = it.kind, atMs = it.atMs, color = it.color) },
)

internal fun CustomLivenessStartWire.toSession(): CustomLivenessSession = CustomLivenessSession(
    livenessSessionId = id,
    script = script?.toScript()
        ?: throw DeepIDVException.validation("Custom liveness start returned no challenge script."),
)

internal fun LivenessUploadUrlsWire.toUrls(): LivenessUploadUrls = LivenessUploadUrls(
    frameUploadUrls = frameUploadUrls,
    frameKeys = frameKeys,
    timelineUploadUrl = timelineUploadUrl,
    timelineKey = timelineKey,
    clipUploadUrl = clipUploadUrl,
    clipKey = clipKey,
)

internal fun LivenessResultWire.toResult(): FaceLivenessResult = FaceLivenessResult(
    status = status.toStatus(),
    confidence = confidence,
    passed = passed,
)

internal fun LivenessResultWire.StatusWire.toStatus(): FaceLivenessResult.Status = when (this) {
    LivenessResultWire.StatusWire.SUCCEEDED -> FaceLivenessResult.Status.SUCCEEDED
    LivenessResultWire.StatusWire.IN_PROGRESS -> FaceLivenessResult.Status.IN_PROGRESS
    LivenessResultWire.StatusWire.FAILED -> FaceLivenessResult.Status.FAILED
}
