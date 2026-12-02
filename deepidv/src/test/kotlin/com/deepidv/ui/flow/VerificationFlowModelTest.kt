package com.deepidv.ui.flow

import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVVerificationResult
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.IdentityVerifyResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private val verdict = IdentityVerifyResult(
    verified = true,
    document = IdentityVerifyResult.Document(
        documentType = "national_id",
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
    faceMatch = IdentityVerifyResult.FaceMatch(isMatch = true, confidence = 87.25, threshold = 80.0),
    overallConfidence = 88.75,
    documentFrontKey = "front-key",
    documentBackKey = "back-key",
    selfieKey = "selfie-key",
)

private fun image() = FileInput.Bytes(byteArrayOf(1, 2, 3))

private class ResultRecorder {
    var result: Result<DeepIDVVerificationResult>? = null
        private set
    var count: Int = 0
        private set

    val record: (Result<DeepIDVVerificationResult>) -> Unit = { outcome ->
        result = outcome
        count++
    }

    fun error(): DeepIDVException {
        val thrown = assertNotNull(result, "nothing was reported").exceptionOrNull()
        return assertIs<DeepIDVException>(thrown)
    }
}

/** What the verify call was handed, for the tests that care. */
private class VerifyCall(
    val front: FileInput,
    val back: FileInput?,
    val selfie: FileInput,
    val type: DocumentType,
)

class VerificationFlowModelTest {

    private fun TestScope.model(
        recorder: ResultRecorder,
        calls: MutableList<VerifyCall> = mutableListOf(),
        verify: suspend () -> IdentityVerifyResult = { verdict },
    ) = VerificationFlowModel(
        scope = this,
        verify = { front, back, selfie, type ->
            calls += VerifyCall(front, back, selfie, type)
            verify()
        },
        onResult = recorder.record,
    )

    @Test
    fun `the flow runs picker to document to selfie to verdict`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val model = model(recorder, calls)

        assertEquals(VerificationFlowModel.Step.SELECT_TYPE, model.step.value)

        model.selectType(DocumentType.ID_CARD)
        assertEquals(VerificationFlowModel.Step.CAPTURE_DOCUMENT, model.step.value)
        assertEquals(DocumentType.ID_CARD, model.documentType)

        model.documentCaptured(front = image(), back = image())
        assertEquals(VerificationFlowModel.Step.CAPTURE_SELFIE, model.step.value)

        model.selfieCaptured(image())
        assertEquals(VerificationFlowModel.Step.VERIFYING, model.step.value)
        advanceUntilIdle()

        assertEquals(1, calls.size)
        assertEquals(DocumentType.ID_CARD, calls.single().type)
        assertNotNull(calls.single().back)
        assertEquals(verdict, recorder.result?.getOrNull()?.identity)
    }

    @Test
    fun `the selfie goes straight to verification`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val model = model(recorder, calls)

        model.selectType(DocumentType.ID_CARD)
        model.documentCaptured(front = image(), back = null)
        model.selfieCaptured(image())
        assertEquals(VerificationFlowModel.Step.VERIFYING, model.step.value)
        advanceUntilIdle()

        assertEquals(1, calls.size)
        assertEquals(DeepIDVVerificationResult(verdict), recorder.result?.getOrNull())
    }

    @Test
    fun `a document with no reverse side still verifies`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val model = model(recorder, calls)

        model.selectType(DocumentType.PASSPORT)
        model.documentCaptured(front = image(), back = null)
        model.selfieCaptured(image())
        advanceUntilIdle()

        assertNull(calls.single().back)
        assertEquals(DocumentType.PASSPORT, calls.single().type)
    }

    @Test
    fun `an error from verification passes through untouched`() = runTest {
        val recorder = ResultRecorder()
        val failure = DeepIDVException.timeout("Request timed out after 30s")
        val model = model(recorder, verify = { throw failure })

        model.selectType(DocumentType.ID_CARD)
        model.documentCaptured(front = image(), back = null)
        model.selfieCaptured(image())
        advanceUntilIdle()

        assertEquals(failure, recorder.result?.exceptionOrNull())
    }

    @Test
    fun `something unexpected during verification is reported as a capture failure`() = runTest {
        val recorder = ResultRecorder()
        val model = model(recorder, verify = { throw IllegalStateException("boom") })

        model.selectType(DocumentType.ID_CARD)
        model.documentCaptured(front = image(), back = null)
        model.selfieCaptured(image())
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
        assertEquals("Identity verification failed.", recorder.error().message)
    }

    @Test
    fun `a failed document capture ends the flow without verifying`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val model = model(recorder, calls)

        model.selectType(DocumentType.ID_CARD)
        model.documentFailed(DeepIDVException.captureFailed("no frame"))
        advanceUntilIdle()

        assertTrue(calls.isEmpty())
        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
    }

    @Test
    fun `a failed selfie capture ends the flow without verifying`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val model = model(recorder, calls)

        model.selectType(DocumentType.ID_CARD)
        model.documentCaptured(front = image(), back = null)
        model.selfieFailed(DeepIDVException.cancelled("Selfie capture was cancelled."))
        advanceUntilIdle()

        assertTrue(calls.isEmpty())
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `cancelling mid-flow ends it once`() = runTest {
        val recorder = ResultRecorder()
        val model = model(recorder)

        model.selectType(DocumentType.ID_CARD)
        model.cancel()
        model.cancel()

        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `cancelling while verifying abandons the request and reports once`() = runTest {
        val recorder = ResultRecorder()
        var verifyCompleted = false
        val model = model(recorder, verify = {
            delay(5_000)
            verifyCompleted = true
            verdict
        })

        model.selectType(DocumentType.PASSPORT)
        model.documentCaptured(front = image(), back = null)
        model.selfieCaptured(image())
        assertEquals(VerificationFlowModel.Step.VERIFYING, model.step.value)
        assertFalse(model.finished.value)

        model.cancel()
        advanceUntilIdle()

        assertTrue(model.finished.value)
        assertFalse(verifyCompleted, "the verify call should have been cancelled")
        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `a result arriving after the flow ended is ignored`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val model = model(recorder, calls)

        model.selectType(DocumentType.ID_CARD)
        model.cancel()
        // A capture screen that reports late must not restart a flow that is over.
        model.documentCaptured(front = image(), back = null)
        model.selfieCaptured(image())
        advanceUntilIdle()

        assertEquals(1, recorder.count)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `steps taken out of order are ignored`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val model = model(recorder, calls)

        // A selfie before a document, and a type chosen after the picker is gone.
        model.selfieCaptured(image())
        assertEquals(VerificationFlowModel.Step.SELECT_TYPE, model.step.value)

        model.selectType(DocumentType.ID_CARD)
        model.selectType(DocumentType.PASSPORT)
        advanceUntilIdle()

        assertEquals(DocumentType.ID_CARD, model.documentType)
        assertTrue(calls.isEmpty())
        assertEquals(0, recorder.count)
    }
}
