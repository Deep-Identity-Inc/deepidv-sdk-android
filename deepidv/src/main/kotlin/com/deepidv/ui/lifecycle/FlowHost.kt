package com.deepidv.ui.lifecycle

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.UUID

/**
 * Holds one flow screen's run across configuration changes — the Android
 * counterpart of the iOS view's `@StateObject` model.
 *
 * Deviation from spec §2.5: the run state survives configuration changes
 * (rotation, dark-mode switch, locale change), so a run is never created twice
 * and the step in progress is neither restarted nor re-submitted. Process
 * death is **not** auto-resumed: the host is rebuilt empty and the screen
 * starts a fresh run from the source it was given.
 *
 * When the host is cleared — its owner's store was cleared — [cancelOnClear]
 * runs, and the step models' work is cancelled with [viewModelScope]. A screen
 * removed while its owner lives on (hidden in an `if`, swapped without
 * Navigation) is not cleared: [BindFlowLifecycle] cancels the run and drops the
 * step models itself.
 */
internal class FlowHost : ViewModel() {

    /** Per-step models, so a rotation mid-step resumes the same step. */
    val stepModels: StepModelStore = StepModelStore(viewModelScope)

    /**
     * Cancels the run; invoked from [onCleared].
     *
     * Contract: it must deliver the run's result synchronously (no launched
     * coroutine) — [viewModelScope] is already cancelled when it runs, so
     * work launched there never starts.
     */
    var cancelOnClear: (() -> Unit)? = null

    private val retained = HashMap<String, Any>()

    /** Builds the model for [key] once, with [viewModelScope]; later calls return it. */
    fun <T : Any> retain(key: String, create: (CoroutineScope) -> T): T {
        @Suppress("UNCHECKED_CAST")
        return retained.getOrPut(key) { create(viewModelScope) } as T
    }

    override fun onCleared() {
        cancelOnClear?.invoke()
        cancelOnClear = null
        stepModels.retainOnly(null)
        retained.clear()
    }
}

/**
 * Step models keyed by step instance. Each model gets its own child scope of
 * [parent], so dropping a step cancels that step's work without touching the
 * run, and cancelling the parent cancels every step.
 */
internal class StepModelStore(private val parent: CoroutineScope) {

    private class Entry(val model: Any, val scope: CoroutineScope)

    private val entries = LinkedHashMap<String, Entry>()

    /** The model for [key], built with a fresh child scope on first use. */
    fun <T : Any> obtain(key: String, create: (CoroutineScope) -> T): T {
        entries[key]?.let {
            @Suppress("UNCHECKED_CAST")
            return it.model as T
        }
        val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
        val model = create(scope)
        entries[key] = Entry(model, scope)
        return model
    }

    /** Drops every model except [key] and cancels its work; `null` drops all. */
    fun retainOnly(key: String?) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val (entryKey, entry) = iterator.next()
            if (entryKey != key) {
                iterator.remove()
                entry.scope.cancel()
            }
        }
    }
}

/**
 * Carries a run's result to whichever `onResult` is attached now.
 *
 * A result produced while no callback is attached (between a rotation's
 * dispose and the new composition's attach) is buffered and handed to the
 * next [attach], once. By default ([oneResult]) a run has one result: every
 * [deliver] after the first is ignored. A screen whose contract is one result
 * per attempt (the standalone liveness screen, where Try again starts a new
 * attempt) passes `oneResult = false`, and every result is passed on in order.
 */
internal class ResultSink<T>(private val oneResult: Boolean = true) {

    private val lock = Any()
    private var target: ((Result<T>) -> Unit)? = null
    private val pending = ArrayDeque<Result<T>>()
    private var delivered = false

    /** Targets [target]; buffered results are delivered to it, then cleared. */
    fun attach(target: (Result<T>) -> Unit) {
        val buffered = synchronized(lock) {
            this.target = target
            pending.toList().also { pending.clear() }
        }
        buffered.forEach(target)
    }

    fun detach() {
        synchronized(lock) { target = null }
    }

    /** Delivers [result] to the attached target, or buffers it until one attaches. */
    fun deliver(result: Result<T>) {
        val current = synchronized(lock) {
            if (oneResult && delivered) return
            delivered = true
            target.also { if (it == null) pending.addLast(result) }
        }
        current?.invoke(result)
    }
}

/**
 * Whether leaving composition should cancel the run: not while the Activity is
 * being recreated for a configuration change, otherwise yes (the host
 * navigated away or hid the screen — iOS `onDisappear { model.cancel() }`).
 *
 * Without a `ViewModelStoreOwner` ([hasOwner] false) the host is a plain
 * `remember`: a configuration change loses it and nothing ever clears it, so
 * the run is cancelled then too rather than left running with no screen.
 */
internal fun shouldCancelOnDispose(isChangingConfigurations: Boolean?, hasOwner: Boolean): Boolean =
    !hasOwner || isChangingConfigurations != true

/**
 * The [FlowHost] for this screen instance, keyed by a saveable id so a
 * configuration change finds the same host. Without a [LocalViewModelStoreOwner]
 * (a bare `ComposeView`) the host survives recomposition only, and a
 * configuration change cancels the run (see [shouldCancelOnDispose]).
 */
@Composable
internal fun rememberFlowHost(): FlowHost {
    val key = rememberSaveable { "deepidv-flow-" + UUID.randomUUID() }
    return if (LocalViewModelStoreOwner.current != null) {
        viewModel(key = key) { FlowHost() }
    } else {
        remember { FlowHost() }
    }
}

/**
 * Leaving composition. On a configuration change the run and its step models
 * are kept, unless there is no store owner to keep them in ([hasOwner]).
 * Otherwise [cancel] runs first, while [sink] is still attached so its result
 * reaches the leaving composition's callback, and then [stepModels] are
 * dropped so no step work (an upload, a submit) outlives the cancelled run. The
 * sink is detached last either way.
 */
internal fun disposeFlow(
    isChangingConfigurations: Boolean?,
    cancel: () -> Unit,
    stepModels: StepModelStore,
    sink: ResultSink<*>,
    hasOwner: Boolean,
) {
    if (shouldCancelOnDispose(isChangingConfigurations, hasOwner)) {
        cancel()
        stepModels.retainOnly(null)
    }
    sink.detach()
}

/**
 * Routes [sink]'s result to the latest [onResult], and on leaving composition
 * for any reason other than a configuration change cancels the run and drops
 * its [stepModels] (see [disposeFlow]).
 *
 * Contract: [cancel] must deliver the run's result to [sink] synchronously (no
 * launched coroutine) — the sink is detached right after it returns, and when
 * the owner is being cleared the host's `viewModelScope` is already cancelled.
 */
@Composable
internal fun <T> BindFlowLifecycle(
    sink: ResultSink<T>,
    stepModels: StepModelStore,
    onResult: (Result<T>) -> Unit,
    cancel: () -> Unit,
) {
    val latestOnResult by rememberUpdatedState(onResult)
    val latestCancel by rememberUpdatedState(cancel)
    val activity = LocalActivity.current
    // Matches rememberFlowHost: with no owner the host does not outlive a rotation.
    val hasOwner = LocalViewModelStoreOwner.current != null
    DisposableEffect(sink) {
        sink.attach { latestOnResult(it) }
        onDispose {
            disposeFlow(activity?.isChangingConfigurations, latestCancel, stepModels, sink, hasOwner)
        }
    }
}
