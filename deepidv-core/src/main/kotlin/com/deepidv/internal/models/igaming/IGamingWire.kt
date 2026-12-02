package com.deepidv.internal.models.igaming

import com.deepidv.AntiCheatResult
import com.deepidv.IPCheckResult
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The body of `POST /v1/igaming/anti-cheat`. [image] is raw base64 with no
 * `data:` prefix. A `null` [deviceFingerprint] is omitted from the JSON.
 */
@Serializable
internal data class AntiCheatRequest(
    @SerialName("session_id") val sessionId: String,
    val image: String,
    @SerialName("device_fingerprint") val deviceFingerprint: String? = null,
)

/** The body shared by `POST /v1/igaming/vpn-detection` and `/ip-jurisdiction`. */
@Serializable
internal data class IPCheckRequest(
    @SerialName("session_id") val sessionId: String,
    @SerialName("ip_address") val ipAddress: String,
)

/** The anti-cheat answer. Both fields are required strings, mapped leniently by hand. */
@Serializable
internal data class AntiCheatResultWire(
    val verdict: String,
    val action: String,
)

/**
 * The IP-check answer. [verdict] and [action] are required; [evidence] is
 * free-form JSON, so it is read as a [JsonObject] and stringified by hand.
 */
@Serializable
internal data class IPCheckResultWire(
    val verdict: String,
    val action: String,
    val evidence: JsonObject? = null,
    val escalation: EscalationWire? = null,
)

@Serializable
internal data class EscalationWire(
    val decision: String,
    val type: String,
    val reason: String,
)

internal fun AntiCheatResultWire.toAntiCheatResult(): AntiCheatResult = AntiCheatResult(
    verdict = when (verdict) {
        "DUPLICATE" -> AntiCheatResult.Verdict.Duplicate
        "UNIQUE" -> AntiCheatResult.Verdict.Unique
        "UNAVAILABLE" -> AntiCheatResult.Verdict.Unavailable
        "SELF_EXCLUSION" -> AntiCheatResult.Verdict.SelfExclusion
        else -> AntiCheatResult.Verdict.Unknown(verdict)
    },
    action = when (action) {
        "allow" -> AntiCheatResult.Action.Allow
        "flag" -> AntiCheatResult.Action.Flag
        "manual-review" -> AntiCheatResult.Action.ManualReview
        "block" -> AntiCheatResult.Action.Block
        else -> AntiCheatResult.Action.Unknown(action)
    },
)

internal fun IPCheckResultWire.toIPCheckResult(): IPCheckResult = IPCheckResult(
    verdict = when (verdict) {
        "HIT" -> IPCheckResult.Verdict.Hit
        "CLEAR" -> IPCheckResult.Verdict.Clear
        "UNAVAILABLE" -> IPCheckResult.Verdict.Unavailable
        else -> IPCheckResult.Verdict.Unknown(verdict)
    },
    action = action,
    evidence = evidence?.mapValues { (_, value) -> stringify(value) }.orEmpty(),
    escalation = escalation?.let {
        IPCheckResult.Escalation(decision = it.decision, type = it.type, reason = it.reason)
    },
)

/**
 * Renders one evidence value as a string, as iOS does: a string as its content,
 * a boolean or number as its literal, `null` as `"null"`, and a nested
 * container as `"<unsupported>"`.
 */
private fun stringify(value: JsonElement): String = when {
    value is JsonNull -> "null"
    value !is JsonPrimitive -> "<unsupported>"
    value.isString -> value.content
    value.booleanOrNull != null -> value.content
    else -> value.content.toLongOrNull()?.toString() ?: value.content.toDouble().toString()
}
