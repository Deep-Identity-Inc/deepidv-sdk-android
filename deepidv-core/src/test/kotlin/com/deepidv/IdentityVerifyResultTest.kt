package com.deepidv

import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.IdentityVerifyWire
import com.deepidv.internal.models.toResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IdentityVerifyResultTest {

    private val body = """
        {
          "verified": true,
          "document": {
            "documentType": "drivers_license",
            "fullName": "Ada Lovelace",
            "firstName": "Ada",
            "lastName": "Lovelace",
            "dateOfBirth": "1815-12-10",
            "gender": "F",
            "nationality": "GBR",
            "documentNumber": "P1234567",
            "expirationDate": "2030-01-01",
            "issuingCountry": "GBR",
            "address": "12 Analytical Way",
            "confidence": 91.5
          },
          "faceDetection": { "faceDetected": true, "confidence": 99.1 },
          "faceMatch": { "isMatch": true, "confidence": 87.25, "threshold": 80.0 },
          "overallConfidence": 88.75
        }
    """.trimIndent()

    private fun decode(json: String) = DeepIDVJson.decodeFromString<IdentityVerifyWire>(json)

    @Test
    fun `the nested blocks decode one level for one level`() {
        val wire = decode(body)

        assertTrue(wire.verified)
        assertEquals("drivers_license", wire.document.documentType)
        assertEquals("Ada Lovelace", wire.document.fullName)
        assertTrue(wire.faceDetection.faceDetected)
        assertTrue(wire.faceMatch.isMatch)
        assertEquals(80.0, wire.faceMatch.threshold)
    }

    @Test
    fun `an absent document address decodes to null`() {
        val withoutAddress = body.replace("\"address\": \"12 Analytical Way\",\n", "")

        assertNull(decode(withoutAddress).document.address)
    }

    @Test
    fun `every confidence keeps the zero to one hundred scale it arrived on`() {
        val wire = decode(body)

        assertEquals(91.5, wire.document.confidence)
        assertEquals(99.1, wire.faceDetection.confidence)
        assertEquals(87.25, wire.faceMatch.confidence)
        assertEquals(88.75, wire.overallConfidence)
    }

    @Test
    fun `the mapper adds all three image keys`() {
        val result = decode(body).toResult(
            frontKey = "front-key",
            backKey = "back-key",
            selfieKey = "selfie-key",
        )

        assertEquals("front-key", result.documentFrontKey)
        assertEquals("back-key", result.documentBackKey)
        assertEquals("selfie-key", result.selfieKey)
        assertEquals(88.75, result.overallConfidence)
    }

    @Test
    fun `the back key stays null when only a front was uploaded`() {
        val result = decode(body).toResult(
            frontKey = "front-key",
            backKey = null,
            selfieKey = "selfie-key",
        )

        assertNull(result.documentBackKey)
        assertEquals("selfie-key", result.selfieKey)
    }
}
