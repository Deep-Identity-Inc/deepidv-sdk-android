@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.liveness

import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private fun session(id: String = "sess-123") = LivenessSession(
    livenessSessionId = id,
    region = "us-east-1",
    credentials = LivenessSession.Credentials(
        accessKeyId = "ASIA123",
        secretAccessKey = "shh",
        sessionToken = "token-abc",
        expiration = "2026-08-18T12:15:00Z",
    ),
    expiresAt = "2026-08-18T12:15:00Z",
)

private fun verdict(passed: Boolean = true) = FaceLivenessResult(
    status = FaceLivenessResult.Status.SUCCEEDED,
    confidence = if (passed) 92.5 else 41.0,
    passed = passed,
)

private class ResultRecorder {
    var result: Result<FaceLivenessResult>? = null
        private set
    var count: Int = 0
        private set

    val record: (Result<FaceLivenessResult>) -> Unit = { outcome ->
        result = outcome
        count++
    }

    fun error(): DeepIDVException {
        val thrown = assertNotNull(result, "nothing was reported").exceptionOrNull()
        return assertIs<DeepIDVException>(thrown)
    }
}

private fun livenessModel(
    scope: CoroutineScope,
    recorder: ResultRecorder,
    creates: MutableList<Unit>,
    fetches: MutableList<String>,
    confidenceThreshold: Int?,
    createSession: suspend () -> LivenessSession,
    fetchResult: suspend (String) -> FaceLivenessResult,
) = FaceLivenessModel(
    scope = scope,
    createSession = {
        creates += Unit
        createSession()
    },
    fetchResult = { id ->
        fetches += id
        fetchResult(id)
    },
    confidenceThreshold = confidenceThreshold,
    onResult = recorder.record,
)

class FaceLivenessModelTest {

    private fun TestScope.model(
        recorder: ResultRecorder,
        creates: MutableList<Unit> = mutableListOf(),
        fetches: MutableList<String> = mutableListOf(),
        confidenceThreshold: Int? = null,
        createSession: suspend () -> LivenessSession = { session() },
        fetchResult: suspend (String) -> FaceLivenessResult = { verdict() },
    ) = livenessModel(this, recorder, creates, fetches, confidenceThreshold, createSession, fetchResult)

    @Test
    fun `starting opens one session and shows the detector without reporting`() = runTest {
        val recorder = ResultRecorder()
        val creates = mutableListOf<Unit>()
        val model = model(recorder, creates)

        assertEquals(FaceLivenessModel.State.Idle, model.state.value)
        model.start()
        assertEquals(FaceLivenessModel.State.Creating, model.state.value)
        advanceUntilIdle()

        val presenting = assertIs<FaceLivenessModel.State.Presenting>(model.state.value)
        assertEquals("sess-123", presenting.session.livenessSessionId)
        assertEquals(1, creates.size)
        assertEquals(0, recorder.count)
    }

    @Test
    fun `a completed challenge is followed by the verdict read`() = runTest {
        val recorder = ResultRecorder()
        val fetches = mutableListOf<String>()
        val model = model(recorder, fetches = fetches)

        model.start()
        advanceUntilIdle()
        model.handleCompletion(Result.success(Unit))
        assertEquals(FaceLivenessModel.State.Fetching, model.state.value)
        advanceUntilIdle()

        assertEquals(listOf("sess-123"), fetches)
        assertEquals(verdict(), assertIs<FaceLivenessModel.State.Finished>(model.state.value).result)
        assertEquals(1, recorder.count)
        assertEquals(verdict(), recorder.result?.getOrNull())
    }

    @Test
    fun `a verdict that did not pass is reported as a success`() = runTest {
        val recorder = ResultRecorder()
        val model = model(recorder, fetchResult = { verdict(passed = false) })

        model.start()
        advanceUntilIdle()
        model.handleCompletion(Result.success(Unit))
        advanceUntilIdle()

        assertTrue(recorder.result?.isSuccess == true)
        assertEquals(false, recorder.result?.getOrNull()?.passed)
    }

    @Test
    fun `a failed challenge is reported with the error the detector gave`() = runTest {
        val recorder = ResultRecorder()
        val model = model(recorder)
        val mapped = DeepIDVException.faceLivenessProviderError("Face did not match oval within time limit.")

        model.start()
        advanceUntilIdle()
        model.handleCompletion(Result.failure(mapped))

        assertEquals(mapped, assertIs<FaceLivenessModel.State.Failed>(model.state.value).error)
        assertEquals(mapped, recorder.result?.exceptionOrNull())
        assertEquals(1, recorder.count)
    }

    @Test
    fun `a failure while opening the session ends the attempt`() = runTest {
        val recorder = ResultRecorder()
        val failure = DeepIDVException.insufficientFunds("Insufficient funds")
        val model = model(recorder, createSession = { throw failure })

        model.start()
        advanceUntilIdle()

        assertEquals(failure, assertIs<FaceLivenessModel.State.Failed>(model.state.value).error)
        assertEquals(1, recorder.count)
    }

    @Test
    fun `something unexpected is reported as a capture failure`() = runTest {
        val recorder = ResultRecorder()
        val model = model(recorder, createSession = { throw IllegalStateException("boom") })

        model.start()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CAPTURE_FAILED, recorder.error().kind)
        assertEquals("Face liveness failed unexpectedly.", recorder.error().message)
    }

    @Test
    fun `a timeout reading the verdict ends the attempt`() = runTest {
        val recorder = ResultRecorder()
        val timeout = DeepIDVException.timeout("Face-liveness result still in progress after 20s")
        val model = model(recorder, fetchResult = { throw timeout })

        model.start()
        advanceUntilIdle()
        model.handleCompletion(Result.success(Unit))
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.TIMEOUT, recorder.error().kind)
        assertEquals(timeout, assertIs<FaceLivenessModel.State.Failed>(model.state.value).error)
    }

    @Test
    fun `a threshold out of range fails before a session is opened`() = runTest {
        val recorder = ResultRecorder()
        val creates = mutableListOf<Unit>()
        val model = model(recorder, creates, confidenceThreshold = 101)

        model.start()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.VALIDATION, recorder.error().kind)
        assertEquals("confidenceThreshold must be between 1 and 100.", recorder.error().message)
        assertTrue(creates.isEmpty())
    }

    @Test
    fun `cancelling reports once and only while there is something to cancel`() = runTest {
        val recorder = ResultRecorder()
        val model = model(recorder)

        model.start()
        advanceUntilIdle()
        model.cancel()
        model.cancel()

        assertEquals(DeepIDVException.Kind.CANCELLED, recorder.error().kind)
        assertEquals("Face liveness was cancelled.", recorder.error().message)
        assertEquals(1, recorder.count)
    }

    @Test
    fun `cancelling after a verdict changes nothing`() = runTest {
        val recorder = ResultRecorder()
        val model = model(recorder)

        model.start()
        advanceUntilIdle()
        model.handleCompletion(Result.success(Unit))
        advanceUntilIdle()
        model.cancel()

        assertEquals(1, recorder.count)
        assertTrue(recorder.result?.isSuccess == true)
        assertIs<FaceLivenessModel.State.Finished>(model.state.value)
    }

    @Test
    fun `retrying opens a fresh session and re-arms reporting`() = runTest {
        val recorder = ResultRecorder()
        val creates = mutableListOf<Unit>()
        val model = model(recorder, creates)

        model.start()
        advanceUntilIdle()
        model.cancel()
        assertEquals(1, recorder.count)

        model.retry()
        advanceUntilIdle()

        assertEquals(2, creates.size)
        assertIs<FaceLivenessModel.State.Presenting>(model.state.value)
        // The earlier cancellation stays reported exactly once; the new attempt
        // has yet to produce anything of its own.
        assertEquals(1, recorder.count)

        model.handleCompletion(Result.success(Unit))
        advanceUntilIdle()
        assertEquals(2, recorder.count)
        assertTrue(recorder.result?.isSuccess == true)
    }

    @Test
    fun `a completion arriving before the detector is up is ignored`() = runTest {
        val recorder = ResultRecorder()
        val fetches = mutableListOf<String>()
        val model = model(recorder, fetches = fetches)

        model.handleCompletion(Result.success(Unit))
        advanceUntilIdle()

        assertEquals(FaceLivenessModel.State.Idle, model.state.value)
        assertTrue(fetches.isEmpty())
        assertEquals(0, recorder.count)
    }

    @Test
    fun `starting twice opens only one session`() = runTest {
        val recorder = ResultRecorder()
        val creates = mutableListOf<Unit>()
        val model = model(recorder, creates)

        model.start()
        model.start()
        advanceUntilIdle()

        assertEquals(1, creates.size)
    }

    @Test
    fun `a scope that goes away reports nothing`() = runTest {
        val recorder = ResultRecorder()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val model = livenessModel(
            scope = scope,
            recorder = recorder,
            creates = mutableListOf(),
            fetches = mutableListOf(),
            confidenceThreshold = null,
            createSession = {
                delay(1_000)
                session()
            },
            fetchResult = { verdict() },
        )

        model.start()
        scope.cancel()
        advanceUntilIdle()

        assertEquals(0, recorder.count)
        assertEquals(FaceLivenessModel.State.Creating, model.state.value)
    }
}
