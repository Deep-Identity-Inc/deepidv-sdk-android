package com.deepidv.ui.flow

import com.deepidv.AntiCheatResult
import com.deepidv.ApiErrorCode
import com.deepidv.DeepIDVException
import com.deepidv.DeepIDVVerificationResult
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.IdentityVerifyResult
import com.deepidv.R
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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

/** Stands in for the anti-cheat call: records each image, then answers or throws. */
private class AntiCheatSpy {
    val images = mutableListOf<FileInput>()
    var result = AntiCheatResult(AntiCheatResult.Verdict.Unique, AntiCheatResult.Action.Allow)
    var error: Throwable? = null

    /** When set, the check waits on it before answering. */
    var gate: CompletableDeferred<Unit>? = null

    val check: suspend (FileInput) -> AntiCheatResult = { image ->
        images += image
        gate?.await()
        error?.let { throw it }
        result
    }
}

class VerificationFlowModelTest {

    private fun TestScope.model(
        recorder: ResultRecorder,
        calls: MutableList<VerifyCall> = mutableListOf(),
        antiCheat: AntiCheatSpy? = null,
        verify: suspend () -> IdentityVerifyResult = { verdict },
    ) = VerificationFlowModel(
        scope = this,
        antiCheat = antiCheat?.check,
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
    fun `a finished flow holds none of the applicant's images`() = runTest {
        // Verified.
        val verified = model(ResultRecorder())
        verified.selectType(DocumentType.ID_CARD)
        verified.documentCaptured(front = image(), back = image())
        verified.selfieCaptured(image())
        advanceUntilIdle()
        assertTrue(verified.finished.value)
        assertFalse(verified.holdsCaptures)

        // Cancelled after the document was captured.
        val cancelled = model(ResultRecorder())
        cancelled.selectType(DocumentType.ID_CARD)
        cancelled.documentCaptured(front = image(), back = image())
        assertTrue(cancelled.holdsCaptures)
        cancelled.cancel()
        assertFalse(cancelled.holdsCaptures)

        // Ended by a selfie failure.
        val failed = model(ResultRecorder())
        failed.selectType(DocumentType.ID_CARD)
        failed.documentCaptured(front = image(), back = null)
        failed.selfieFailed(DeepIDVException.captureFailed("camera died"))
        assertFalse(failed.holdsCaptures)

        // Ended by the verify call failing.
        val rejected = model(ResultRecorder(), verify = { throw DeepIDVException.timeout("slow") })
        rejected.selectType(DocumentType.ID_CARD)
        rejected.documentCaptured(front = image(), back = image())
        rejected.selfieCaptured(image())
        advanceUntilIdle()
        assertFalse(rejected.holdsCaptures)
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

    // Anti-cheat (iOS VerificationFlowModelTests).

    /** Picks a passport, captures it and takes [selfie]. */
    private fun VerificationFlowModel.captureAll(selfie: FileInput = image()) {
        selectType(DocumentType.PASSPORT)
        documentCaptured(front = image(), back = null)
        selfieCaptured(selfie)
    }

    @Test
    fun `anti-cheat runs between selfie and verify and rides the result`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val gate = CompletableDeferred<Unit>()
        val spy = AntiCheatSpy().apply {
            result = AntiCheatResult(AntiCheatResult.Verdict.Duplicate, AntiCheatResult.Action.Flag)
            this.gate = gate
        }
        val model = model(recorder, calls, antiCheat = spy)

        model.captureAll()
        assertEquals(VerificationFlowModel.Step.ANTI_CHEAT, model.step.value)

        // Held inside the anti-cheat call: verify must not have run yet.
        runCurrent()
        assertEquals(1, spy.images.size)
        assertTrue(calls.isEmpty(), "verify ran before anti-cheat finished")
        assertEquals(0, recorder.count)

        gate.complete(Unit)
        advanceUntilIdle()

        // A flagged duplicate does not end the flow: the host reads it off the result.
        assertEquals(1, spy.images.size)
        assertEquals(1, calls.size)
        assertEquals(
            AntiCheatResult(AntiCheatResult.Verdict.Duplicate, AntiCheatResult.Action.Flag),
            recorder.result?.getOrNull()?.antiCheat,
        )
        assertEquals(verdict, recorder.result?.getOrNull()?.identity)
    }

    @Test
    fun `anti-cheat reuses the captured selfie`() = runTest {
        val recorder = ResultRecorder()
        val spy = AntiCheatSpy()
        val calls = mutableListOf<VerifyCall>()
        val model = model(recorder, calls, antiCheat = spy)
        val selfie = FileInput.Bytes(byteArrayOf(0xAA.toByte(), 0xBB.toByte()))

        model.captureAll(selfie)
        advanceUntilIdle()

        assertSame(selfie, spy.images.single())
        assertSame(selfie, calls.single().selfie)
    }

    @Test
    fun `a blocked anti-cheat ends the flow without verifying`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val spy = AntiCheatSpy().apply {
            result = AntiCheatResult(AntiCheatResult.Verdict.Duplicate, AntiCheatResult.Action.Block)
        }
        val model = model(recorder, calls, antiCheat = spy)

        model.captureAll()
        advanceUntilIdle()

        assertTrue(calls.isEmpty())
        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.ANTI_CHEAT_BLOCKED, recorder.error().kind)
        assertEquals(
            "The anti-cheat check blocked this session (verdict: duplicate).",
            recorder.error().message,
        )
    }

    @Test
    fun `the blocked message names the verdict as iOS does`() {
        assertEquals("duplicate", AntiCheatResult.Verdict.Duplicate.debugName())
        assertEquals("unique", AntiCheatResult.Verdict.Unique.debugName())
        assertEquals("unavailable", AntiCheatResult.Verdict.Unavailable.debugName())
        assertEquals("selfExclusion", AntiCheatResult.Verdict.SelfExclusion.debugName())
        assertEquals("unknown(\"FACE_SWAP\")", AntiCheatResult.Verdict.Unknown("FACE_SWAP").debugName())
    }

    @Test
    fun `an anti-cheat error ends the flow like other steps`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val spy = AntiCheatSpy().apply { error = DeepIDVException.notFound("Session not found") }
        val model = model(recorder, calls, antiCheat = spy)

        model.captureAll()
        advanceUntilIdle()

        assertTrue(calls.isEmpty())
        assertEquals(DeepIDVException.Kind.NOT_FOUND, recorder.error().kind)
    }

    @Test
    fun `a session without an anti-cheat step ends the flow as a conflict`() = runTest {
        // The backend's real answer (spec §2.5 deviation): a 409, not a 200 UNAVAILABLE.
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val spy = AntiCheatSpy().apply {
            error = DeepIDVException.conflict("Step not configured", apiCode = ApiErrorCode.STEP_NOT_CONFIGURED)
        }
        val model = model(recorder, calls, antiCheat = spy)

        model.captureAll()
        advanceUntilIdle()

        assertTrue(calls.isEmpty())
        assertEquals(DeepIDVException.Kind.CONFLICT, recorder.error().kind)
        assertEquals(ApiErrorCode.STEP_NOT_CONFIGURED, recorder.error().apiCode)
    }

    @Test
    fun `a flow without anti-cheat skips the step`() = runTest {
        val recorder = ResultRecorder()
        val model = model(recorder)
        val steps = mutableListOf<VerificationFlowModel.Step>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.step.toList(steps) }

        model.captureAll()
        advanceUntilIdle()

        assertTrue(recorder.result?.isSuccess == true)
        assertNull(recorder.result?.getOrNull()?.antiCheat)
        assertFalse(VerificationFlowModel.Step.ANTI_CHEAT in steps, "steps were $steps")
    }

    @Test
    fun `something unexpected during anti-cheat is a network failure`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val spy = AntiCheatSpy().apply { error = IllegalStateException("boom") }
        val model = model(recorder, calls, antiCheat = spy)

        model.captureAll()
        advanceUntilIdle()

        assertTrue(calls.isEmpty())
        assertEquals(DeepIDVException.Kind.NETWORK, recorder.error().kind)
        assertEquals("Anti-cheat check failed.", recorder.error().message)
    }

    @Test
    fun `cancelling during the anti-cheat check abandons it and reports once`() = runTest {
        val recorder = ResultRecorder()
        val calls = mutableListOf<VerifyCall>()
        val spy = AntiCheatSpy().apply { gate = CompletableDeferred() }
        val model = model(recorder, calls, antiCheat = spy)

        model.captureAll()
        advanceUntilIdle()
        assertEquals(VerificationFlowModel.Step.ANTI_CHEAT, model.step.value)
        assertEquals(1, spy.images.size)

        model.cancel()
        // Reported synchronously, before anything else runs.
        assertEquals(1, recorder.count)
        spy.gate?.complete(Unit)
        advanceUntilIdle()

        assertTrue(calls.isEmpty())
        assertEquals(1, recorder.count)
        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
    }

    @Test
    fun `each wait has its own title`() {
        assertEquals(
            R.string.deepidv_checking_your_photo,
            guidedProgressTitle(VerificationFlowModel.Step.ANTI_CHEAT),
        )
        assertEquals(
            R.string.deepidv_verifying_your_identity,
            guidedProgressTitle(VerificationFlowModel.Step.VERIFYING),
        )
        assertNull(guidedProgressTitle(VerificationFlowModel.Step.SELECT_TYPE))
    }
}
