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
 * When the host is cleared — its screen left composition for good —
 * [cancelOnClear] runs, and the step models' work is cancelled with
 * [viewModelScope].
 */
internal class FlowHost : ViewModel() {

    /** Per-step models, so a rotation mid-step resumes the same step. */
    val stepModels: StepModelStore = StepModelStore(viewModelScope)

    /** Cancels the run; invoked from [onCleared]. */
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
 * Carries a run's single result to whichever `onResult` is attached now.
 *
 * A result produced while no callback is attached (between a rotation's
 * dispose and the new composition's attach) is buffered and handed to the
 * next [attach], once.
 */
internal class ResultSink<T> {

    private val lock = Any()
    private var target: ((Result<T>) -> Unit)? = null
    private var pending: Result<T>? = null

    /** Targets [target]; a buffered result is delivered to it, then cleared. */
    fun attach(target: (Result<T>) -> Unit) {
        val buffered = synchronized(lock) {
            this.target = target
            pending.also { pending = null }
        }
        buffered?.let(target)
    }

    fun detach() {
        synchronized(lock) { target = null }
    }

    /** Delivers to the attached target, or buffers until one attaches. */
    fun deliver(result: Result<T>) {
        val current = synchronized(lock) {
            target.also { if (it == null) pending = result }
        }
        current?.invoke(result)
    }
}

/**
 * Whether leaving composition should cancel the run: not while the Activity is
 * being recreated for a configuration change, otherwise yes (the host
 * navigated away or hid the screen — iOS `onDisappear { model.cancel() }`).
 */
internal fun shouldCancelOnDispose(isChangingConfigurations: Boolean?): Boolean =
    isChangingConfigurations != true

/**
 * The [FlowHost] for this screen instance, keyed by a saveable id so a
 * configuration change finds the same host. Without a [LocalViewModelStoreOwner]
 * (a bare `ComposeView`) the host survives recomposition only.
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
 * Routes [sink]'s result to the latest [onResult], and cancels the run when
 * the screen leaves composition for any reason other than a configuration
 * change. Cancel runs before detach, so the cancellation's result reaches this
 * composition's callback.
 */
@Composable
internal fun <T> BindFlowLifecycle(
    sink: ResultSink<T>,
    onResult: (Result<T>) -> Unit,
    cancel: () -> Unit,
) {
    val latestOnResult by rememberUpdatedState(onResult)
    val latestCancel by rememberUpdatedState(cancel)
    val activity = LocalActivity.current
    DisposableEffect(sink) {
        sink.attach { latestOnResult(it) }
        onDispose {
            if (shouldCancelOnDispose(activity?.isChangingConfigurations)) latestCancel()
            sink.detach()
        }
    }
}
