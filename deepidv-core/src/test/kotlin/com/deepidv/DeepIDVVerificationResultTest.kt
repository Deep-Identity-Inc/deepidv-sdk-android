package com.deepidv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class DeepIDVVerificationResultTest {

    private fun identity(verified: Boolean = true) = IdentityVerifyResult(
        verified = verified,
        document = IdentityVerifyResult.Document(
            documentType = "passport",
            fullName = "Ada Lovelace",
            firstName = "Ada",
            lastName = "Lovelace",
            dateOfBirth = "1815-12-10",
            gender = "F",
            nationality = "GBR",
            documentNumber = "P1234567",
            expirationDate = "2030-01-01",
            issuingCountry = "GBR",
            address = null,
            confidence = 91.5,
        ),
        faceDetection = IdentityVerifyResult.FaceDetection(faceDetected = true, confidence = 99.1),
        faceMatch = IdentityVerifyResult.FaceMatch(
            isMatch = true,
            confidence = 87.25,
            threshold = 80.0,
        ),
        overallConfidence = 88.75,
        documentFrontKey = "front-key",
        documentBackKey = null,
        selfieKey = "selfie-key",
    )

    @Test
    fun `it carries the identity verdict through untouched`() {
        val result = DeepIDVVerificationResult(identity = identity())

        assertEquals("Ada Lovelace", result.identity.document.fullName)
        assertEquals("selfie-key", result.identity.selfieKey)
    }

    private fun liveness(passed: Boolean = true) = FaceLivenessResult(
        status = FaceLivenessResult.Status.SUCCEEDED,
        confidence = if (passed) 92.5 else 41.0,
        passed = passed,
    )

    @Test
    fun `liveness is absent unless the flow collected one`() {
        assertNull(DeepIDVVerificationResult(identity = identity()).liveness)
    }

    @Test
    fun `a verdict that did not pass is carried rather than dropped`() {
        val result =
            DeepIDVVerificationResult(identity = identity(), liveness = liveness(passed = false))

        assertEquals(false, result.liveness?.passed)
        assertEquals(41.0, result.liveness?.confidence)
    }

    @Test
    fun `two results are equal when the verdict they wrap is`() {
        assertEquals(
            DeepIDVVerificationResult(identity = identity()),
            DeepIDVVerificationResult(identity = identity()),
        )
        assertNotEquals(
            DeepIDVVerificationResult(identity = identity()),
            DeepIDVVerificationResult(identity = identity(verified = false)),
        )
        assertNotEquals(
            DeepIDVVerificationResult(identity = identity(), liveness = liveness()),
            DeepIDVVerificationResult(identity = identity(), liveness = liveness(passed = false)),
        )
    }
}
