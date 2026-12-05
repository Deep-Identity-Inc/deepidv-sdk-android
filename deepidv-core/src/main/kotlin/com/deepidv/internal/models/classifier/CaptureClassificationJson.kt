package com.deepidv.internal.models.classifier

import com.deepidv.classifier.CaptureClassificationPayload
import com.deepidv.classifier.DocumentTier
import com.deepidv.classifier.FrameDiagnostic
import com.deepidv.classifier.TierCaptureClassification
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * The classifier's submission fields, built as JSON trees rather than
 * `@Serializable` classes: some keys must go out as an explicit `null`, and
 * `explicitNulls = false` would drop a `null` property. A `JsonNull` inside a
 * `JsonElement` is written as-is.
 */

/** Keyed by [DocumentTier.wireValue], in tier order. */
internal fun CaptureClassificationPayload.toJson(): JsonObject = buildJsonObject {
    DocumentTier.entries.forEach { tier ->
        tiers[tier]?.let { put(tier.wireValue, it.toJson()) }
    }
}

/**
 * `document_type, trust, confidence, top3, votes, capture_mode, model_version,
 * capture_rotation, diagnostics?`. `model_version` is sent as `null` when absent;
 * `diagnostics` only when there are frames.
 */
internal fun TierCaptureClassification.toJson(): JsonObject = buildJsonObject {
    put("document_type", documentType)
    put("trust", trust.wireValue)
    put("confidence", confidence)
    // Each candidate is a pair, the same as on the way in: ["class_id", 0.81].
    put(
        "top3",
        JsonArray(top3.map { JsonArray(listOf(JsonPrimitive(it.id), JsonPrimitive(it.confidence))) }),
    )
    put("votes", votes)
    put("capture_mode", captureMode.wireValue)
    put("model_version", modelVersion?.let(::JsonPrimitive) ?: JsonNull)
    put("capture_rotation", captureRotation)
    if (frames.isNotEmpty()) {
        put(
            "diagnostics",
            buildJsonObject {
                put("orientation_mode", TierCaptureClassification.ORIENTATION_MODE)
                put("frames", buildJsonArray { frames.forEach { add(it.toJson()) } })
            },
        )
    }
}

/** Every key is sent, `null` when it has no value. */
private fun FrameDiagnostic.toJson(): JsonObject = buildJsonObject {
    put("t", t)
    put("rot", rot)
    put("top1", top1)
    put("conf", conf)
    put("margin", margin)
    put("area", area)
    put("edge", edge)
    put("decision", decision)
}
