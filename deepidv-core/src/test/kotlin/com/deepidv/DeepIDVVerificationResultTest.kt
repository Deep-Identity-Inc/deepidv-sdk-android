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
    }

    // iOS: verificationResultPairsIdentityWithAntiCheat
    @Test
    fun `it pairs the identity verdict with the anti-cheat result`() {
        val antiCheat = AntiCheatResult(AntiCheatResult.Verdict.Unique, AntiCheatResult.Action.Allow)
        val result = DeepIDVVerificationResult(identity = identity(), antiCheat = antiCheat)

        assertEquals(true, result.identity.verified)
        assertEquals(antiCheat, result.antiCheat)
    }

    // iOS: verificationResultDefaultsAntiCheatToNil
    @Test
    fun `the anti-cheat result defaults to null`() {
        assertNull(DeepIDVVerificationResult(identity = identity()).antiCheat)
    }

    // iOS: verificationResultIsEquatable
    @Test
    fun `two results differ when only their anti-cheat results do`() {
        val a = DeepIDVVerificationResult(identity = identity())
        val b = DeepIDVVerificationResult(identity = identity())
        val c = DeepIDVVerificationResult(
            identity = identity(),
            antiCheat = AntiCheatResult(AntiCheatResult.Verdict.Duplicate, AntiCheatResult.Action.Flag),
        )

        assertEquals(a, b)
        assertNotEquals(a, c)
    }
}
