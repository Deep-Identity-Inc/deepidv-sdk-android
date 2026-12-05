package com.deepidv.classifier

import com.deepidv.DocumentType
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.classifier.DetectAnswerWire
import com.deepidv.internal.models.classifier.toDetectAnswer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentClassCatalogTest {
    @Test
    fun `the catalogue is pinned to its split`() {
        val kinds = DocumentClassCatalog.kinds
        assertEquals(114, kinds.size)
        assertEquals(72, kinds.values.count { it == DocumentClassKind.DRIVERS_LICENCE })
        assertEquals(12, kinds.values.count { it == DocumentClassKind.FEDERAL })
        assertEquals(8, kinds.values.count { it == DocumentClassKind.HEALTH_CARD })
        assertEquals(18, kinds.values.count { it == DocumentClassKind.ID_CARD })
        assertEquals(4, kinds.values.count { it == DocumentClassKind.PASSPORT })
        assertNull(kinds["no_id"])
    }

    @Test
    fun `an unknown class has no kind or group`() {
        assertNull(DocumentClassCatalog.kind("xx_new_dl"))
        assertNull(DocumentClassCatalog.groupOf("xx_new_dl"))
        assertFalse(DocumentClassCatalog.isHealthCard("xx_new_dl"))
    }

    @Test
    fun `classes fall into their groups`() {
        val expected = mapOf(
            "ca_on_dl" to DocumentGroup.DRIVERS_LICENCE,
            "gb_dvla_dl" to DocumentGroup.DRIVERS_LICENCE,
            "gb_dvla_dl_prov" to DocumentGroup.DRIVERS_LICENCE,
            "us_tx_dl" to DocumentGroup.DRIVERS_LICENCE,
            "ca_ab_id" to DocumentGroup.NATIONAL,
            "ca_on_hc" to DocumentGroup.NATIONAL,
            "ca_citizenship_card" to DocumentGroup.NATIONAL,
            "ca_nexus_card" to DocumentGroup.NATIONAL,
            "ca_indian_status_card" to DocumentGroup.NATIONAL,
            "us_pr_card" to DocumentGroup.PERMANENT_RESIDENT,
            "ca_dnd_ndi20" to DocumentGroup.MILITARY,
            "ca_firearms_license_new" to DocumentGroup.FIREARM,
            "ca_passport" to DocumentGroup.PASSPORT,
            "us_passport_book" to DocumentGroup.PASSPORT,
            // classifier v17
            "br_dl" to DocumentGroup.DRIVERS_LICENCE,
            "sv_dl" to DocumentGroup.DRIVERS_LICENCE,
            "us_pr_dl" to DocumentGroup.DRIVERS_LICENCE,
            "br_id" to DocumentGroup.NATIONAL,
            "cr_id" to DocumentGroup.NATIONAL,
            "do_id" to DocumentGroup.NATIONAL,
            "ng_nin" to DocumentGroup.NATIONAL,
            "gb_passport" to DocumentGroup.PASSPORT,
            "us_passport_card" to DocumentGroup.PASSPORT,
            "ca_pr_card" to DocumentGroup.PERMANENT_RESIDENT,
        )
        for ((id, group) in expected) {
            assertEquals(group, DocumentClassCatalog.groupOf(id), id)
        }
        // Every listed class has a group.
        assertTrue(DocumentClassCatalog.kinds.keys.all { DocumentClassCatalog.groupOf(it) != null })
    }

    @Test
    fun `health cards are flagged`() {
        assertTrue(DocumentClassCatalog.isHealthCard("ca_on_hc"))
        assertTrue(DocumentClassCatalog.isHealthCard("ca_bc_id"), "the Services Card replaced the health card")
        assertFalse(DocumentClassCatalog.isHealthCard("ca_bc_dl"))
        assertFalse(DocumentClassCatalog.isHealthCard("ca_bc_dl_bcsc"))
        assertFalse(DocumentClassCatalog.isHealthCard("ca_on_dl"))
    }

    @Test
    fun `the ID card licence confusion is recognised both ways and only that pair`() {
        assertTrue(DocumentClassCatalog.isIdCardLicenceMixup("ca_ab_id", DocumentGroup.DRIVERS_LICENCE))
        assertTrue(DocumentClassCatalog.isIdCardLicenceMixup("ca_on_dl", DocumentGroup.NATIONAL))
        assertFalse(DocumentClassCatalog.isIdCardLicenceMixup("ca_on_hc", DocumentGroup.DRIVERS_LICENCE))
        assertFalse(DocumentClassCatalog.isIdCardLicenceMixup("ca_ab_id", DocumentGroup.PASSPORT))
        assertFalse(DocumentClassCatalog.isIdCardLicenceMixup("ca_on_dl", null))
    }

    @Test
    fun `picked document types map to groups and health policies`() {
        assertEquals(DocumentGroup.DRIVERS_LICENCE, DocumentClassCatalog.groupFor(DocumentType.DRIVERS_LICENSE))
        assertEquals(DocumentGroup.NATIONAL, DocumentClassCatalog.groupFor(DocumentType.ID_CARD))
        assertEquals(DocumentGroup.PASSPORT, DocumentClassCatalog.groupFor(DocumentType.PASSPORT))
        assertNull(DocumentClassCatalog.groupFor(DocumentType.AUTO))
        assertEquals(HealthPolicy.STRICT, DocumentClassCatalog.healthPolicy(DocumentType.DRIVERS_LICENSE))
        assertEquals(HealthPolicy.STRICT, DocumentClassCatalog.healthPolicy(DocumentType.ID_CARD))
        assertEquals(HealthPolicy.STRICT, DocumentClassCatalog.healthPolicy(DocumentType.AUTO))
        assertEquals(HealthPolicy.API_ONLY, DocumentClassCatalog.healthPolicy(DocumentType.PASSPORT))
    }
}

class DetectAnswerDecodingTest {
    private fun decode(json: String): DetectAnswer =
        DeepIDVJson.decodeFromString<DetectAnswerWire>(json).toDetectAnswer()

    @Test
    fun `decodes a full answer`() {
        val answer = decode(
            """
            {"present": true, "box": {"xyxy": [12, 34, 560, 380], "score": 0.97},
             "document_type": {"id": "ca_on_dl", "confidence": 0.81,
                               "top3": [["ca_on_dl", 0.81], ["ca_ab_dl", 0.07], ["us_ga_dl", 0.02]]},
             "model_version": "m-test"}
            """,
        )
        assertTrue(answer.present)
        assertEquals(DetectAnswer.Box(xyxy = listOf(12.0, 34.0, 560.0, 380.0), score = 0.97), answer.box)
        assertEquals("ca_on_dl", answer.documentType?.id)
        assertEquals(0.81, answer.documentType?.confidence)
        assertEquals(listOf("ca_on_dl", "ca_ab_dl", "us_ga_dl"), answer.documentType?.top3?.map { it.id })
        assertEquals(DetectAnswer.Candidate(id = "ca_on_dl", confidence = 0.81), answer.top)
        assertEquals("m-test", answer.modelVersion)
    }

    @Test
    fun `decodes an answer with no card`() {
        val answer = decode("""{"present": false, "box": null}""")
        assertFalse(answer.present)
        assertNull(answer.box)
        assertNull(answer.documentType)
        assertNull(answer.top)
    }

    @Test
    fun `decodes an unnamed type with its guesses`() {
        val answer = decode(
            """{"present": true, "document_type": {"id": null, "confidence": 0.31, "top3": [["us_tx_dl", 0.31]]}}""",
        )
        assertNull(answer.documentType?.id)
        assertEquals("us_tx_dl", answer.top?.id)
    }
}
