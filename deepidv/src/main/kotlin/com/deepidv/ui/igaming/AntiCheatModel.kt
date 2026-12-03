package com.deepidv.ui.igaming

import com.deepidv.AntiCheatResult
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The capture → check → report machine behind the anti-cheat screen. Ported from
 * iOS `AntiCheatModel`. It touches no camera: the screen presents the selfie
 * capture and forwards its outcome to [imageCaptured] / [captureFailed].
 *
 * [onResult] fires **once per attempt**: with the verdict (a duplicate or
 * unavailable verdict is a success, the endpoint is fail-soft) or with the
 * failure. [retry] re-arms a fresh capture, so the next attempt reports again,
 * and a cancelled check's late result is dropped.
 *
 * Android differs from iOS in one place: [cancel] before the attempt has
 * reported ([State.Idle], [State.Capturing] or [State.Checking]) reports
 * `CANCELLED` once and leaves the model in [State.Cancelled]; a running check is
 * cancelled and its late result dropped. iOS drops the late result silently and
 * reports nothing when the view goes away mid-capture. The captured image is
 * not retained after the attempt ends.
 *
 * Every entry point is called on one thread (the screen's, Main).
 */
internal class AntiCheatModel(
    private val scope: CoroutineScope,
    private val check: suspend (FileInput) -> AntiCheatResult,
    private val onResult: (Result<AntiCheatResult>) -> Unit,
) {

    /** Where the attempt is. [Finished] and [Failed] are terminal per attempt. */
    sealed interface State {
        data object Idle : State

        data object Capturing : State

        data object Checking : State

        data class Finished(val result: AntiCheatResult) : State

        data class Failed(val error: DeepIDVException) : State

        /**
         * The attempt was cancelled before it reported, and `CANCELLED` was reported.
         * Terminal and blank: back belongs to the host, which removes the screen.
         */
        data object Cancelled : State

        /** Whether back belongs to the check (it is running) rather than to the host. */
        val ownsBack: Boolean
            get() = this == Checking
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    /** Arms the capture step. A no-op unless [State.Idle]. */
    fun start() {
        if (_state.value != State.Idle) return
        _state.value = State.Capturing
    }

    /** The capture produced a face photo: run the check. Only from [State.Capturing]. */
    fun imageCaptured(image: FileInput) {
        if (_state.value != State.Capturing) return
        _state.value = State.Checking
        // LAZY, so `job` is assigned before the body can run.
        val attempt = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = check(image)
                ensureActive()
                emit(Result.success(result))
            } catch (e: CancellationException) {
                throw e
            } catch (e: DeepIDVException) {
                ensureActive()
                emit(Result.failure(e))
            } catch (e: Exception) {
                ensureActive()
                emit(Result.failure(DeepIDVException.network("Anti-cheat check failed unexpectedly.", e)))
            }
        }
        job = attempt
        attempt.start()
    }

    /** The capture failed (permission, cancel, camera). From [State.Capturing] or [State.Idle]. */
    fun captureFailed(error: DeepIDVException) {
        val current = _state.value
        if (current != State.Capturing && current != State.Idle) return
        emit(Result.failure(error))
    }

    /** Try again: abandons the current attempt and re-arms for a fresh capture. */
    fun retry() {
        if (_state.value == State.Cancelled) return
        job?.cancel()
        job = null
        _state.value = State.Capturing
    }

    /**
     * Ends an attempt that has not reported yet (before or during the capture,
     * or while checking): reports `CANCELLED` once. A no-op once the attempt has
     * reported ([State.Finished], [State.Failed], [State.Cancelled]).
     */
    fun cancel() {
        when (_state.value) {
            State.Idle, State.Capturing, State.Checking -> Unit
            is State.Finished, is State.Failed, State.Cancelled -> return
        }
        job?.cancel()
        job = null
        _state.value = State.Cancelled
        onResult(Result.failure(DeepIDVException.cancelled("The anti-cheat check was cancelled.")))
    }

    /** Lands a terminal state and reports it, once per attempt. */
    private fun emit(result: Result<AntiCheatResult>) {
        when (_state.value) {
            is State.Finished, is State.Failed, State.Cancelled -> return
            else -> Unit
        }
        job = null
        _state.value = result.fold(
            onSuccess = { State.Finished(it) },
            onFailure = { State.Failed(it as DeepIDVException) },
        )
        onResult(result)
    }
}
