@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.liveness

import com.deepidv.DeepIDVException
import com.deepidv.FaceLivenessResult
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Sequences a liveness check: open a session, hand it to the detector, read the
 * verdict back.
 *
 * Knows nothing about the detector, Compose or Android — the session and the
 * verdict both arrive through suspending lambdas, and completion arrives as a
 * single call. That is what lets the whole sequence, including the awkward parts
 * like a retry mid-fetch, run under a test scheduler with no camera anywhere.
 *
 * Camera permission is deliberately not this class's problem: the screen settles
 * that before it ever calls [start], because a session minted for someone who
 * then refuses the camera is a wasted credit.
 */
internal class FaceLivenessModel(
    private val scope: CoroutineScope,
    private val createSession: suspend () -> LivenessSession,
    private val fetchResult: suspend (livenessSessionId: String) -> FaceLivenessResult,
    private val confidenceThreshold: Int?,
    private val onResult: (Result<FaceLivenessResult>) -> Unit,
) {

    /** Where the check currently is. */
    sealed interface State {
        /** Nothing has started, or a retry has wound things back. */
        data object Idle : State

        /** Asking the API for a session. */
        data object Creating : State

        /** The detector is on screen and running the challenge. */
        data class Presenting(val session: LivenessSession) : State

        /** The challenge is over and the verdict is being read. */
        data object Fetching : State

        /** A verdict arrived — including one that says the face was not live. */
        data class Finished(val result: FaceLivenessResult) : State

        /** The check did not produce a verdict. */
        data class Failed(val error: DeepIDVException) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    /**
     * Opens a session, unless one is already on the way.
     *
     * The threshold is checked first and locally. It costs a credit to find out
     * from the server that a number was out of range, and nothing is learned by
     * paying it.
     */
    fun start() {
        if (_state.value != State.Idle) return
        if (confidenceThreshold != null && confidenceThreshold !in 1..100) {
            fail(DeepIDVException.validation("confidenceThreshold must be between 1 and 100."))
            return
        }

        _state.value = State.Creating
        job = scope.launch {
            val session = try {
                createSession()
            } catch (e: DeepIDVException) {
                fail(e)
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                fail(unexpected(e))
                return@launch
            }
            // A session that arrives after a cancel or a retry belongs to an
            // attempt nobody is watching any more.
            if (_state.value == State.Creating) _state.value = State.Presenting(session)
        }
    }

    /**
     * Takes the detector's outcome.
     *
     * Success here means the challenge ran, not that the person was live — the
     * detector is never told the score. [outcome]'s failure is whatever the
     * detector raised, already mapped.
     */
    fun handleCompletion(outcome: Result<Unit>) {
        val presenting = _state.value as? State.Presenting ?: return
        outcome.fold(
            onSuccess = { fetchVerdict(presenting.session.livenessSessionId) },
            onFailure = { error -> fail(asDeepIDVException(error)) },
        )
    }

    /**
     * Starts over with a session that has never been used.
     *
     * Credentials are single-use and short-lived, so there is nothing to salvage
     * from the previous attempt whether it failed outright or simply decided
     * against the person.
     */
    fun retry() {
        job?.cancel()
        job = null
        _state.value = State.Idle
        start()
    }

    /** Ends the check as a cancellation, which is not a failure. */
    fun cancel() {
        if (_state.value.isTerminal) return
        job?.cancel()
        job = null
        fail(DeepIDVException.cancelled("Face liveness was cancelled."))
    }

    private fun fetchVerdict(livenessSessionId: String) {
        _state.value = State.Fetching
        job = scope.launch {
            val result = try {
                fetchResult(livenessSessionId)
            } catch (e: DeepIDVException) {
                fail(e)
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                fail(unexpected(e))
                return@launch
            }
            settle(State.Finished(result), Result.success(result))
        }
    }

    private fun fail(error: DeepIDVException) {
        settle(State.Failed(error), Result.failure(error))
    }

    /**
     * Moves to a terminal state and reports it, at most once per attempt.
     *
     * The guard is the state itself rather than a flag, which is what makes
     * [retry] re-arm reporting for free: it winds the state back to [State.Idle],
     * and the next outcome is once again the first one of its attempt.
     */
    private fun settle(next: State, outcome: Result<FaceLivenessResult>) {
        if (_state.value.isTerminal) return
        _state.value = next
        onResult(outcome)
    }

    /**
     * Everything a host catches from this screen is a [DeepIDVException], so
     * anything else is wrapped rather than passed through and breaking that.
     */
    private fun asDeepIDVException(error: Throwable): DeepIDVException =
        error as? DeepIDVException ?: unexpected(error)

    private fun unexpected(cause: Throwable): DeepIDVException =
        DeepIDVException.captureFailed("Face liveness failed unexpectedly.", cause)
}

/** Whether the check is over and has already reported. */
internal val FaceLivenessModel.State.isTerminal: Boolean
    get() = this is FaceLivenessModel.State.Finished || this is FaceLivenessModel.State.Failed
