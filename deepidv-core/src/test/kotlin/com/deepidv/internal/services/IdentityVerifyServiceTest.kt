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

private const val VERIFY_PATH = "/v1/identity/verify"

private val verifyBody = """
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

class IdentityVerifyServiceTest {

    @Test
    fun `all three images upload and only the front and selfie are sent`() = runTest {
        val transport = uploadRoutingStub(endpointBody = verifyBody)

        val result = transport.identityVerifyService().verify(
            documentFront = FileInput.Bytes(jpegBytes),
            documentBack = FileInput.Bytes(jpegBytes),
            selfie = FileInput.Bytes(jpegBytes),
            type = DocumentType.DRIVERS_LICENSE,
        )

        assertEquals(3, transport.uploadRequests.size)
        val body = transport.endpointBodyFor(VERIFY_PATH)
        assertTrue(body.contains("\"documentImage\":\"key-0\""), body)
        assertTrue(body.contains("\"faceImage\":\"key-2\""), body)
        assertTrue(!body.contains("key-1"), body)
        assertEquals("key-1", result.documentBackKey)
    }

    @Test
    fun `without a back image the selfie is still the last key`() = runTest {
        val transport = uploadRoutingStub(endpointBody = verifyBody)

        val result = transport.identityVerifyService().verify(
            documentFront = FileInput.Bytes(jpegBytes),
            selfie = FileInput.Bytes(jpegBytes),
        )

        assertEquals(2, transport.uploadRequests.size)
        assertEquals("key-0", result.documentFrontKey)
        assertNull(result.documentBackKey)
        assertEquals("key-1", result.selfieKey)
        assertTrue(transport.endpointBodyFor(VERIFY_PATH).contains("\"faceImage\":\"key-1\""))
    }

    @Test
    fun `the document type defaults to auto`() = runTest {
        val transport = uploadRoutingStub(endpointBody = verifyBody)

        transport.identityVerifyService().verify(
            documentFront = FileInput.Bytes(jpegBytes),
            selfie = FileInput.Bytes(jpegBytes),
        )

        assertTrue(transport.endpointBodyFor(VERIFY_PATH).contains("\"documentType\":\"auto\""))
    }

    @Test
    fun `the nested verdict decodes onto the result`() = runTest {
        val transport = uploadRoutingStub(endpointBody = verifyBody)

        val result = transport.identityVerifyService().verify(
            documentFront = FileInput.Bytes(jpegBytes),
            selfie = FileInput.Bytes(jpegBytes),
        )

        assertTrue(result.verified)
        assertEquals("Ada Lovelace", result.document.fullName)
        assertEquals(91.5, result.document.confidence)
        assertTrue(result.faceDetection.faceDetected)
        assertEquals(80.0, result.faceMatch.threshold)
        assertEquals(88.75, result.overallConfidence)
    }

    @Test
    fun `an api error propagates unchanged`() = runTest {
        val transport = uploadRoutingStub(endpointStatus = 403, endpointBody = """{"error":"denied"}""")

        val error = assertFailsWith<DeepIDVException> {
            transport.identityVerifyService().verify(
                documentFront = FileInput.Bytes(jpegBytes),
                selfie = FileInput.Bytes(jpegBytes),
            )
        }

        assertEquals(DeepIDVException.Kind.AUTHORIZATION, error.kind)
    }

    @Test
    fun `an unreadable selfie fails before anything is sent`() = runTest {
        val transport = uploadRoutingStub(endpointBody = verifyBody)

        val error = assertFailsWith<DeepIDVException> {
            transport.identityVerifyService().verify(
                documentFront = FileInput.Bytes(jpegBytes),
                selfie = FileInput.Base64("not base64 %%%"),
            )
        }

        assertEquals(DeepIDVException.Kind.VALIDATION, error.kind)
        assertEquals(0, transport.callCount)
    }
}
