package com.deepidv.ui.igaming

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.deepidv.AntiCheatResult
import com.deepidv.DeepIDVClient
import com.deepidv.DeepIDVConfig
import com.deepidv.DeepIDVException
import com.deepidv.FileInput
import com.deepidv.ui.lifecycle.FlowHost
import com.deepidv.ui.lifecycle.disposeFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

/**
 * The screen's lifecycle wiring on the JVM: [FlowHost] stands in for the
 * screen's `rememberFlowHost()`, and each "composition" retains the run the way
 * `AntiCheatCheckScreen` does, attaches its callback (`BindFlowLifecycle`) and
 * calls `start()` (`LaunchedEffect(model)`). A rotation is `disposeFlow` with a
 * configuration change; a removal is `disposeFlow` without one.
 */
class AntiCheatCheckScreenTest {

    private val main = StandardTestDispatcher()

    @BeforeTest fun setMain() = Dispatchers.setMain(main)

    @AfterTest fun resetMain() = Dispatchers.resetMain()

    private val unique = AntiCheatResult(AntiCheatResult.Verdict.Unique, AntiCheatResult.Action.Allow)
    private val selfie = FileInput.Bytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))

    private val verdict = CompletableDeferred<AntiCheatResult>()
    private val checked = mutableListOf<FileInput>()

    /** One composition of the screen over [owner]'s store. */
    private fun compose(owner: ViewModelStore, onResult: (Result<AntiCheatResult>) -> Unit): Pair<FlowHost, AntiCheatRun> {
        val host = ViewModelProvider.create(owner, viewModelFactory { initializer { FlowHost() } })["flow", FlowHost::class]
        val run = host.retainAntiCheatRun { image ->
            checked += image
            verdict.await()
        }
        run.sink.attach(onResult)
        run.model.start()
        return host to run
    }

    @Test
    fun `a rotation keeps the same model and does not re-run the check`() = runTest(main) {
        val owner = ViewModelStore()
        val before = mutableListOf<Result<AntiCheatResult>>()
        val (host, run) = compose(owner) { before += it }
        run.model.imageCaptured(selfie)
        advanceUntilIdle()
        assertEquals(AntiCheatModel.State.Checking, run.model.state.value)

        disposeFlow(isChangingConfigurations = true, run.model::cancel, host.stepModels, run.sink, hasOwner = true)
        val after = mutableListOf<Result<AntiCheatResult>>()
        val (newHost, newRun) = compose(owner) { after += it }
        assertSame(host, newHost)
        assertSame(run.model, newRun.model)
        assertSame(run.sink, newRun.sink)
        assertEquals(AntiCheatModel.State.Checking, newRun.model.state.value)

        verdict.complete(unique)
        advanceUntilIdle()

        assertEquals(listOf<FileInput>(selfie), checked)
        assertEquals(emptyList(), before)
        assertEquals(listOf(Result.success(unique)), after)
        assertEquals(AntiCheatModel.State.Finished(unique), newRun.model.state.value)
        owner.clear()
        assertEquals(1, after.size, "clearing the owner after the verdict reports nothing more")
    }

    @Test
    fun `removal while checking reports cancelled once and drops the late verdict`() = runTest(main) {
        val owner = ViewModelStore()
        val results = mutableListOf<Result<AntiCheatResult>>()
        val (host, run) = compose(owner) { results += it }
        run.model.imageCaptured(selfie)
        advanceUntilIdle()

        disposeFlow(isChangingConfigurations = false, run.model::cancel, host.stepModels, run.sink, hasOwner = true)
        advanceUntilIdle()
        // The owner is cleared later (the Activity finishes): cancelOnClear finds the attempt over.
        owner.clear()
        verdict.complete(unique)
        advanceUntilIdle()

        assertEquals(1, results.size)
        val error = assertIs<DeepIDVException>(results.single().exceptionOrNull())
        assertEquals(DeepIDVException.Kind.CANCELLED, error.kind)
        assertEquals(AntiCheatModel.State.Cancelled, run.model.state.value)
        assertEquals(1, checked.size)
    }

    @Test
    fun `removal while capturing reports cancelled once`() = runTest(main) {
        val owner = ViewModelStore()
        val results = mutableListOf<Result<AntiCheatResult>>()
        val (host, run) = compose(owner) { results += it }
        assertEquals(AntiCheatModel.State.Capturing, run.model.state.value)

        disposeFlow(isChangingConfigurations = false, run.model::cancel, host.stepModels, run.sink, hasOwner = true)
        owner.clear()
        advanceUntilIdle()

        assertEquals(1, results.size)
        assertEquals(DeepIDVException.Kind.CANCELLED, (results.single().exceptionOrNull() as DeepIDVException).kind)
        assertEquals(AntiCheatModel.State.Cancelled, run.model.state.value)
        assertEquals(emptyList(), checked)
    }

    @Test
    fun `clearing the owner while checking reports cancelled once`() = runTest(main) {
        val owner = ViewModelStore()
        val results = mutableListOf<Result<AntiCheatResult>>()
        val (_, run) = compose(owner) { results += it }
        run.model.imageCaptured(selfie)
        advanceUntilIdle()

        owner.clear()
        verdict.complete(unique)
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CANCELLED, (results.single().exceptionOrNull() as DeepIDVException).kind)
        assertEquals(AntiCheatModel.State.Cancelled, run.model.state.value)
    }

    /** iOS `antiCheatCheckViewInstantiatesFromClient`: builds the call; nothing composes on the JVM. */
    @Test
    fun `the screen instantiates with a client and a session`() {
        val client = DeepIDVClient(DeepIDVConfig(apiKey = "sk_test"))
        // The test's value is that this compiles: the public signature and its
        // defaults accept a client and a session. The lambda is never invoked.
        @Suppress("UNUSED_VARIABLE")
        val screen: @Composable () -> Unit = { AntiCheatCheckScreen(client = client, sessionId = "sess-1", onResult = {}) }
    }
}
