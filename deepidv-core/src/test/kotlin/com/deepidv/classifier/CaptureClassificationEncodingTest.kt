package com.deepidv.classifier

import com.deepidv.IdVerificationSubmission
import com.deepidv.SessionUploadSlot
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.classifier.toJson
import com.deepidv.internal.models.workflow.toWire
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private fun parse(text: String): JsonElement = DeepIDVJson.parseToJsonElement(text)

/** The submission as it goes out on the wire, parsed so key order is irrelevant. */
private fun wire(submission: IdVerificationSubmission): JsonObject =
    parse(DeepIDVJson.encodeToString(submission.toWire())).jsonObject

/** Round-trips through text, so whatever the encoder drops is dropped here too. */
private fun encoded(element: JsonElement): JsonElement =
    parse(DeepIDVJson.encodeToString(JsonElement.serializer(), element))

private fun tier(
    id: String = "gb_dvla_dl",
    trust: CaptureTrust = CaptureTrust.API,
    confidence: Double = 0.91,
    votes: Int = 4,
    captureMode: CaptureTrigger = CaptureTrigger.AUTO,
    modelVersion: String? = "m-test",
    rotation: Int = 0,
    frames: List<FrameDiagnostic> = emptyList(),
) = TierCaptureClassification.of(
    documentType = id,
    trust = trust,
    confidence = confidence,
    top3 = listOf(
        DetectAnswer.Candidate(id, confidence),
        DetectAnswer.Candidate("gb_dvla_dl_prov", 0.04),
        DetectAnswer.Candidate("ca_on_dl", 0.01),
        DetectAnswer.Candidate("us_ga_dl", 0.005),
    ),
    votes = votes,
    captureMode = captureMode,
    modelVersion = modelVersion,
    captureRotation = rotation,
    frames = frames,
)

private val uploads = mapOf(
    SessionUploadSlot.ID_FRONT to "k/id_front.jpg",
    SessionUploadSlot.ID_BACK to "k/id_back.jpg",
    SessionUploadSlot.SELFIE_FRONT to "k/selfie_front.jpg",
)

class CaptureClassificationEncodingTest {

    // iOS: aSubmissionWithoutTheClassifierEncodesExactlyAsBefore
    @Test
    fun `a submission without the classifier encodes exactly as before`() {
        val submission = IdVerificationSubmission(
            documentType = "drivers-license",
            secondaryDocumentType = "passport",
            uploads = uploads + (SessionUploadSlot.SECONDARY_ID_FRONT to "k/secondary_id_front.jpg"),
        )
        val golden = parse(
            """{"document_type":"drivers-license","secondary_document_type":"passport",""" +
                """"uploads":{"id_back":"k/id_back.jpg","id_front":"k/id_front.jpg",""" +
                """"secondary_id_front":"k/secondary_id_front.jpg","selfie_front":"k/selfie_front.jpg"}}""",
        )
        assertEquals(golden, wire(submission))
        assertFalse(submission.hasClassifierFields)

        val empty = submission.withClassifierFields(CaptureClassificationPayload(), emptyMap())
        assertEquals(golden, wire(empty))
        assertEquals(submission, empty)
    }

    // iOS: aTierEncodesInSnakeCaseWithTheDiagnostics
    @Test
    fun `a tier encodes in snake case with the diagnostics`() {
        val frame = FrameDiagnostic(
            t = 1840, rot = 0, top1 = "gb_dvla_dl", conf = 0.91, margin = 0.87,
            area = 0.62, edge = 0.031, decision = "classified",
        )
        val golden = parse(
            """{"capture_mode":"auto","capture_rotation":0,"confidence":0.91,""" +
                """"diagnostics":{"frames":[{"area":0.62,"conf":0.91,"decision":"classified","edge":0.031,""" +
                """"margin":0.87,"rot":0,"t":1840,"top1":"gb_dvla_dl"}],"orientation_mode":"none"},""" +
                """"document_type":"gb_dvla_dl","model_version":"m-test",""" +
                """"top3":[["gb_dvla_dl",0.91],["gb_dvla_dl_prov",0.04],["ca_on_dl",0.01]],""" +
                """"trust":"api","votes":4}""",
        )
        assertEquals(golden, encoded(tier(frames = listOf(frame)).toJson()))
    }

    @Test
    fun `a frame with no values sends every key as null`() {
        val frame = FrameDiagnostic(
            t = 2000, rot = 180, top1 = null, conf = null, margin = null,
            area = null, edge = null, decision = FrameDiagnostic.PROBE_DECISION,
        )
        val sent = encoded(tier(frames = listOf(frame)).toJson()).jsonObject
        val golden = parse(
            """{"area":null,"conf":null,"decision":"wrong_way_probe","edge":null,""" +
                """"margin":null,"rot":180,"t":2000,"top1":null}""",
        )
        val frames = sent.getValue("diagnostics").jsonObject.getValue("frames")
        assertEquals(golden, frames.jsonArray.single())
    }

    // iOS: noFramesLeavesOutTheDiagnosticsAndAMissingVersionIsNull
    @Test
    fun `no frames leaves out the diagnostics and a missing version is null`() {
        val sent = encoded(tier(modelVersion = null, captureMode = CaptureTrigger.MANUAL).toJson()).jsonObject

        assertFalse("diagnostics" in sent)
        assertEquals(JsonNull, sent["model_version"])
        assertEquals("manual", sent.getValue("capture_mode").jsonPrimitive.content)
    }

    // iOS: trustFollowsSourceAndStrength (wire half; the TypeSource/TypeStrength half is Phase 5)
    @Test
    fun `trust wire values`() {
        assertEquals(
            listOf("api", "strong_vote", "margin_vote", "weak_vote"),
            CaptureTrust.entries.map { it.wireValue },
        )
    }

    // iOS: valuesAreClampedAndTop3Trimmed
    @Test
    fun `values are clamped and top3 trimmed`() {
        val tier = tier(confidence = 1.2, votes = 9, rotation = 180)

        assertEquals(1.0, tier.confidence)
        assertEquals(5, tier.votes)
        assertEquals(3, tier.top3.size)
        assertEquals(180, tier.captureRotation)
    }

    @Test
    fun `a NaN confidence is sent as zero`() {
        fun of(confidence: Double, top3: List<DetectAnswer.Candidate> = emptyList()) =
            TierCaptureClassification.of(
                documentType = "ca_on_dl",
                trust = CaptureTrust.API,
                confidence = confidence,
                top3 = top3,
                votes = 3,
                captureMode = CaptureTrigger.AUTO,
                modelVersion = null,
                captureRotation = 0,
            )

        assertEquals(0.0, of(Double.NaN).confidence)
        assertEquals(1.0, of(Double.POSITIVE_INFINITY).confidence)
        assertEquals(0.0, of(Double.NEGATIVE_INFINITY).confidence)

        val nan = of(Double.NaN, listOf(DetectAnswer.Candidate("ca_on_dl", Double.NaN)))
        val text = DeepIDVJson.encodeToString(
            JsonElement.serializer(),
            CaptureClassificationPayload(mapOf(DocumentTier.PRIMARY to nan)).tiers.getValue(DocumentTier.PRIMARY).toJson(),
        )
        assertTrue("\"confidence\":0.0" in text, text)
        assertTrue("[\"ca_on_dl\",0.0]" in text, text)
    }

    @Test
    fun `only the last twelve frames are kept and round3 drops what is not finite`() {
        val frames = (0 until 15).map {
            FrameDiagnostic(it, 0, null, null, null, null, null, "identifying")
        }
        val kept = tier(frames = frames).frames

        assertEquals(TierCaptureClassification.FRAME_LOG_CAPACITY, kept.size)
        assertEquals(3, kept.first().t)
        assertEquals(14, kept.last().t)
        assertEquals(0.031, FrameDiagnostic.round3(0.0312))
        assertNull(FrameDiagnostic.round3(Double.NaN))
        assertNull(FrameDiagnostic.round3(null))
    }

    // iOS: aRetakeReplacesItsTierAndAnUnconfirmedFrontRemovesIt
    @Test
    fun `a retake replaces its tier and an unconfirmed front removes it`() {
        var payload = CaptureClassificationPayload()
        payload = payload.recordFront(DocumentTier.PRIMARY, tier())
        payload = payload.recordFront(DocumentTier.PRIMARY, tier(votes = 2, captureMode = CaptureTrigger.MANUAL))
        assertEquals(2, payload.tiers[DocumentTier.PRIMARY]?.votes)

        payload = payload.recordFront(DocumentTier.PRIMARY, null)
        assertTrue(payload.isEmpty)
    }

    // iOS: onlyTiersWhoseFrontIsSubmittedAreSent
    @Test
    fun `only tiers whose front is submitted are sent`() {
        val payload = CaptureClassificationPayload()
            .recordFront(DocumentTier.PRIMARY, tier())
            .recordFront(DocumentTier.SECONDARY, tier("ca_on_dl"))

        val sent = assertNotNull(payload.sent(uploads))
        assertEquals(setOf(DocumentTier.PRIMARY), sent.tiers.keys)
        assertNull(payload.sent(mapOf(SessionUploadSlot.SELFIE_FRONT to "k")))
    }

    // iOS: theSubmissionCarriesTheClassificationAndExtrasBesideUploads
    @Test
    fun `the submission carries the classification and extras beside uploads`() {
        val payload = CaptureClassificationPayload()
            .recordFront(DocumentTier.PRIMARY, tier())
            .recordFront(DocumentTier.SECONDARY, tier("ca_on_dl"))
        val plain = IdVerificationSubmission(documentType = "drivers-license", uploads = uploads)
        val submission = plain.withClassifierFields(
            payload,
            mapOf(
                ExtraFrameSlot.ID_FRONT_1 to "k/x1.jpg",
                ExtraFrameSlot.ID_FRONT_2 to "k/x2.jpg",
                ExtraFrameSlot.SECONDARY_ID_FRONT_1 to "k/stale.jpg",
            ),
        )
        assertTrue(submission.hasClassifierFields)

        val sent = wire(submission)
        val classification = sent.getValue("capture_classification").jsonObject
        assertEquals(setOf("primary"), classification.keys)
        assertEquals(
            "gb_dvla_dl",
            classification.getValue("primary").jsonObject.getValue("document_type").jsonPrimitive.content,
        )
        assertEquals(
            parse("""{"id_front_extra_1":"k/x1.jpg","id_front_extra_2":"k/x2.jpg"}"""),
            sent["extra_frame_uploads"],
        )
        assertEquals(
            setOf("id_front", "id_back", "selfie_front"),
            sent.getValue("uploads").jsonObject.keys,
            "extras never go in uploads",
        )

        // The fallback for an older server drops both fields and nothing else.
        assertEquals(wire(plain), wire(submission.withoutClassifierFields))
        assertEquals(plain, submission.withoutClassifierFields)
    }

    // iOS: extraFrameSlotsAreNamedPerTier
    @Test
    fun `extra frame slots are named per tier`() {
        assertEquals(ExtraFrameSlot.ID_FRONT_1, ExtraFrameSlot.of(DocumentTier.PRIMARY, 1))
        assertEquals(ExtraFrameSlot.TERTIARY_ID_FRONT_2, ExtraFrameSlot.of(DocumentTier.TERTIARY, 2))
        assertNull(ExtraFrameSlot.of(DocumentTier.PRIMARY, 3))
        assertEquals(
            listOf(
                "id_front_extra_1", "id_front_extra_2", "secondary_id_front_extra_1",
                "secondary_id_front_extra_2", "tertiary_id_front_extra_1", "tertiary_id_front_extra_2",
            ),
            ExtraFrameSlot.entries.map { it.wireValue },
        )
        assertTrue(ExtraFrameSlot.entries.all { it.wireValue.startsWith(it.tier.frontSlot.wireValue) })
    }
}
