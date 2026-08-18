package com.deepidv.internal.services

import com.deepidv.DeepIDVException
import com.deepidv.DocumentType
import com.deepidv.FileInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

private const val SCAN_PATH = "/v1/document/scan"

private val fullScanBody = """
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
      "mrzData": "P<GBRLOVELACE<<ADA",
      "rawFields": { "surname": "Lovelace" },
      "confidence": 0.93
    }
""".trimIndent()

private val minimalScanBody = """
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

class DocumentScanServiceTest {

    @Test
    fun `both sides are uploaded but only the front is scanned`() = runTest {
        val transport = uploadRoutingStub(endpointBody = fullScanBody)

        val result = transport.documentScanService().scan(
            front = FileInput.Bytes(jpegBytes),
            back = FileInput.Bytes(jpegBytes),
            type = DocumentType.PASSPORT,
        )

        assertEquals(2, transport.uploadRequests.size)
        val body = transport.endpointBodyFor(SCAN_PATH)
        assertTrue(body.contains("\"image\":\"key-0\""), body)
        assertTrue(!body.contains("key-1"), body)
        assertEquals("key-0", result.frontImageKey)
        assertEquals("key-1", result.backImageKey)
    }

    @Test
    fun `a front-only scan uploads one image and reports no back key`() = runTest {
        val transport = uploadRoutingStub(endpointBody = minimalScanBody)

        val result = transport.documentScanService().scan(front = FileInput.Bytes(jpegBytes))

        assertEquals(1, transport.uploadRequests.size)
        assertEquals("key-0", result.frontImageKey)
        assertNull(result.backImageKey)
    }

    @Test
    fun `the document type defaults to auto`() = runTest {
        val transport = uploadRoutingStub(endpointBody = minimalScanBody)

        transport.documentScanService().scan(front = FileInput.Bytes(jpegBytes))

        assertTrue(transport.endpointBodyFor(SCAN_PATH).contains("\"documentType\":\"auto\""))
    }

    @Test
    fun `a licence goes out under its contract spelling`() = runTest {
        val transport = uploadRoutingStub(endpointBody = minimalScanBody)

        transport.documentScanService().scan(
            front = FileInput.Bytes(jpegBytes),
            type = DocumentType.DRIVERS_LICENSE,
        )

        assertTrue(
            transport.endpointBodyFor(SCAN_PATH).contains("\"documentType\":\"drivers_license\""),
        )
    }

    @Test
    fun `a full response decodes onto the result`() = runTest {
        val transport = uploadRoutingStub(endpointBody = fullScanBody)

        val result = transport.documentScanService().scan(front = FileInput.Bytes(jpegBytes))

        assertEquals("Ada Lovelace", result.fullName)
        assertEquals("12 Analytical Way", result.address)
        assertEquals("P<GBRLOVELACE<<ADA", result.mrzData)
        assertEquals(mapOf("surname" to "Lovelace"), result.rawFields)
        assertEquals(0.93, result.confidence)
    }

    @Test
    fun `a minimal response leaves the optional fields null`() = runTest {
        val transport = uploadRoutingStub(endpointBody = minimalScanBody)

        val result = transport.documentScanService().scan(front = FileInput.Bytes(jpegBytes))

        assertNull(result.address)
        assertNull(result.mrzData)
    }

    @Test
    fun `a rejected request surfaces as validation`() = runTest {
        val transport = uploadRoutingStub(
            endpointStatus = 400,
            endpointBody = """{"error":"image unreadable"}""",
        )

        val error = assertFailsWith<DeepIDVException> {
            transport.documentScanService().scan(front = FileInput.Bytes(jpegBytes))
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(400, error.status)
    }

    @Test
    fun `a rejected key surfaces as authentication`() = runTest {
        val transport = uploadRoutingStub(endpointStatus = 401, endpointBody = """{"error":"nope"}""")

        val error = assertFailsWith<DeepIDVException> {
            transport.documentScanService().scan(front = FileInput.Bytes(jpegBytes))
        }

        assertEquals(DeepIDVException.Kind.AUTHENTICATION, error.kind)
    }

    @Test
    fun `throttling surfaces as a rate limit`() = runTest {
        val transport = uploadRoutingStub(
            endpointStatus = 429,
            endpointBody = """{"error":"slow down"}""",
            endpointHeaders = mapOf("Retry-After" to "30"),
        )

        val error = assertFailsWith<DeepIDVException> {
            transport.documentScanService().scan(front = FileInput.Bytes(jpegBytes))
        }

        assertEquals(DeepIDVException.Kind.RATE_LIMIT, error.kind)
    }

    @Test
    fun `an unreadable input fails before anything is sent`() = runTest {
        val transport = uploadRoutingStub(endpointBody = minimalScanBody)

        val error = assertFailsWith<DeepIDVException> {
            transport.documentScanService().scan(front = FileInput.Base64("not base64 %%%"))
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }

    @Test
    fun `a presign that returns the wrong number of keys is refused`() = runTest {
        val transport = uploadRoutingStub(endpointBody = minimalScanBody)
        // One upload for a two-file batch: the guard has to catch it before a key
        // is read off an index that does not belong to the file it names.
        transport.enqueue(200, """{"uploads":[{"uploadUrl":"$UPLOAD_HOST/0","fileKey":"key-0"}]}""")

        val error = assertFailsWith<DeepIDVException> {
            transport.documentScanService().scan(
                front = FileInput.Bytes(jpegBytes),
                back = FileInput.Bytes(jpegBytes),
            )
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertNull(error.status)
    }
}

class DocumentScanServiceTimeoutTest {

    @Test
    fun `a request that never answers surfaces as a timeout`() = runTest {
        val transport = timingOutTransport(SCAN_PATH, uploadRoutingStub())

        val error = assertFailsWith<DeepIDVException> {
            documentScanServiceOn(transport).scan(front = FileInput.Bytes(jpegBytes))
        }

        assertEquals(DeepIDVException.Kind.TIMEOUT, error.kind)
    }
}
