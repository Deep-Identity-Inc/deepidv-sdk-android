package com.deepidv

import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.DocumentScanWire
import com.deepidv.internal.models.toResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DocumentScanResultTest {

    private val fullBody = """
        {
          "documentType": "passport",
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
          "mrzData": "P<GBRLOVELACE<<ADA<<<<<<<<<<<<<<<<<<<<<<<<<<",
          "rawFields": { "surname": "Lovelace", "given_names": "Ada" },
          "confidence": 0.93
        }
    """.trimIndent()

    private val minimalBody = """
        {
          "documentType": "national_id",
          "fullName": "Grace Hopper",
          "firstName": "Grace",
          "lastName": "Hopper",
          "dateOfBirth": "1906-12-09",
          "gender": "F",
          "nationality": "USA",
          "documentNumber": "A9",
          "expirationDate": "2031-05-05",
          "issuingCountry": "USA",
          "rawFields": {},
          "confidence": 0.5
        }
    """.trimIndent()

    @Test
    fun `a full body decodes every field`() {
        val wire = DeepIDVJson.decodeFromString<DocumentScanWire>(fullBody)

        assertEquals("passport", wire.documentType)
        assertEquals("Ada Lovelace", wire.fullName)
        assertEquals("Ada", wire.firstName)
        assertEquals("Lovelace", wire.lastName)
        assertEquals("1815-12-10", wire.dateOfBirth)
        assertEquals("F", wire.gender)
        assertEquals("GBR", wire.nationality)
        assertEquals("P1234567", wire.documentNumber)
        assertEquals("2030-01-01", wire.expirationDate)
        assertEquals("GBR", wire.issuingCountry)
        assertEquals("12 Analytical Way", wire.address)
        assertEquals(mapOf("surname" to "Lovelace", "given_names" to "Ada"), wire.rawFields)
    }

    @Test
    fun `the two optional fields decode to null when absent`() {
        val wire = DeepIDVJson.decodeFromString<DocumentScanWire>(minimalBody)

        assertNull(wire.address)
        assertNull(wire.mrzData)
        assertEquals(emptyMap(), wire.rawFields)
    }

    @Test
    fun `confidence keeps the zero to one scale it arrived on`() {
        assertEquals(0.93, DeepIDVJson.decodeFromString<DocumentScanWire>(fullBody).confidence)
    }

    @Test
    fun `the mapper adds both image keys`() {
        val result = DeepIDVJson.decodeFromString<DocumentScanWire>(fullBody)
            .toResult(frontKey = "front-key", backKey = "back-key")

        assertEquals("front-key", result.frontImageKey)
        assertEquals("back-key", result.backImageKey)
        assertEquals("Ada Lovelace", result.fullName)
        assertEquals(0.93, result.confidence)
    }

    @Test
    fun `the back key stays null when only a front was uploaded`() {
        val result = DeepIDVJson.decodeFromString<DocumentScanWire>(minimalBody)
            .toResult(frontKey = "front-key", backKey = null)

        assertEquals("front-key", result.frontImageKey)
        assertNull(result.backImageKey)
    }
}
