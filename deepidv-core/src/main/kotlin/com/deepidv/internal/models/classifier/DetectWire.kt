package com.deepidv.internal.models.classifier

import com.deepidv.classifier.DetectAnswer
import com.deepidv.classifier.DetectRequest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * The body of `POST /v1/sessions/{id}/id-capture/detect`. A `null` [frame] or
 * [method] is omitted from the JSON.
 */
@Serializable
internal data class DetectRequestWire(
    @SerialName("image_b64") val imageB64: String,
    @SerialName("scan_id") val scanId: String,
    val frame: Int? = null,
    val method: String? = null,
) {
    companion object {
        fun from(request: DetectRequest) = DetectRequestWire(
            imageB64 = request.imageB64,
            scanId = request.scanId,
            frame = request.frame,
            method = request.method,
        )
    }
}

/** The classifier's answer for one frame. */
@Serializable
internal data class DetectAnswerWire(
    val present: Boolean,
    val box: BoxWire? = null,
    @SerialName("document_type") val documentType: DocumentTypeWire? = null,
    @SerialName("model_version") val modelVersion: String? = null,
)

/** `{"xyxy":[x0,y0,x1,y1],"score"?:n}`, in the pixels of the image that was sent. */
@Serializable
internal data class BoxWire(
    val xyxy: List<Double>,
    val score: Double? = null,
)

/**
 * The classifier's class guess. Each [top3] entry is a `["class_id", confidence]`
 * pair, read positionally. A malformed pair fails the decode, as on iOS: it runs
 * in the property initializer, so it surfaces from deserialization itself.
 */
@Serializable
internal data class DocumentTypeWire(
    val id: String? = null,
    val confidence: Double = 0.0,
    val top3: List<JsonArray> = emptyList(),
) {
    @Transient
    val candidates: List<DetectAnswer.Candidate> = top3.map(::candidate)
}

private fun candidate(pair: JsonArray): DetectAnswer.Candidate {
    val id = (pair.getOrNull(0) as? JsonPrimitive)?.takeIf { it.isString }?.content
    val confidence = (pair.getOrNull(1) as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
    require(id != null && confidence != null) { "A top3 entry must be [\"class_id\", confidence]." }
    return DetectAnswer.Candidate(id = id, confidence = confidence)
}

internal fun DetectAnswerWire.toDetectAnswer(): DetectAnswer = DetectAnswer(
    present = present,
    box = box?.let { DetectAnswer.Box(xyxy = it.xyxy, score = it.score) },
    documentType = documentType?.let {
        DetectAnswer.DocumentTypeGuess(id = it.id, confidence = it.confidence, top3 = it.candidates)
    },
    modelVersion = modelVersion,
)
