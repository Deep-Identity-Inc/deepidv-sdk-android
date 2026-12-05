package com.deepidv.ui.reverify

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.deepidv.DeepIDVException
import com.deepidv.ReVerifyResult
import com.deepidv.ui.capture.permission.AlwaysAuthorizedCamera
import com.deepidv.ui.lifecycle.FlowHost
import com.deepidv.ui.lifecycle.disposeFlow
import com.deepidv.ui.liveness.CaptureResult
import com.deepidv.ui.liveness.TimelineEntry
import com.deepidv.ui.reverify.FakeReVerificationService.Operation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
import kotlin.test.assertTrue

/**
 * The screen's lifecycle wiring on the JVM: [FlowHost] stands in for the
 * screen's `rememberFlowHost()`, and each "composition" retains the run the way
 * `ReVerifyScreen` does, attaches its callback (`BindFlowLifecycle`) and calls
 * `start()` (`LaunchedEffect(model)`). A rotation is `disposeFlow` with a
 * configuration change; a removal is `disposeFlow` without one.
 */
class ReVerifyScreenLifecycleTest {

    private val main = StandardTestDispatcher()

    @BeforeTest fun setMain() = Dispatchers.setMain(main)

    @AfterTest fun resetMain() = Dispatchers.resetMain()

    private val capture = CaptureResult(
        frames = listOf("frame-0".encodeToByteArray()),
        timeline = listOf(TimelineEntry(index = 0, atMs = 0, kind = "checkpoint", value = "0")),
        clip = null,
    )

    private val service = FakeReVerificationService()
    private var servicesBuilt = 0

    /** One composition of the screen over [owner]'s store. */
    private fun compose(owner: ViewModelStore, onResult: (Result<ReVerifyResult>) -> Unit): Pair<FlowHost, ReVerifyRun> {
        val host = ViewModelProvider.create(owner, viewModelFactory { initializer { FlowHost() } })["flow", FlowHost::class]
        val run = host.retainReVerifyRun("wf-1", "a@b.co", AlwaysAuthorizedCamera) { servicesBuilt++; service }
        run.sink.attach(onResult)
        run.model.start()
        return host to run
    }

    private fun TestScope.toDeciding(run: ReVerifyRun) {
        advanceUntilIdle()
        val liveness = assertIs<ReVerifyPhase.Liveness>(run.model.phase.value)
        run.model.captured(capture, liveness.session.livenessSessionId)
        advanceUntilIdle()
        assertEquals(ReVerifyPhase.Deciding, run.model.phase.value)
    }

    @Test
    fun `the model survives a configuration change without a second call`() = runTest(main) {
        val owner = ViewModelStore()
        val gate = service.hang(Operation.COMPLETE)
        val before = mutableListOf<Result<ReVerifyResult>>()
        val (host, run) = compose(owner) { before += it }
        toDeciding(run)

        disposeFlow(isChangingConfigurations = true, run.model::cancel, host.stepModels, run.sink, hasOwner = true)
        val after = mutableListOf<Result<ReVerifyResult>>()
        val (newHost, newRun) = compose(owner) { after += it }
        assertSame(host, newHost)
        assertSame(run.model, newRun.model)
        assertEquals(ReVerifyPhase.Deciding, newRun.model.phase.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("rv-1"), service.completeCalls)
        assertEquals(1, service.createCalls.size)
        assertEquals(1, servicesBuilt)
        assertTrue(service.cancelledCalls.isEmpty())
        assertEquals(emptyList(), before)
        assertEquals(
            listOf(Result.success<ReVerifyResult>(ReVerifyResult.Verified("rv-1", "sess-original", "user-1"))),
            after,
        )
        owner.clear()
        assertEquals(1, after.size, "clearing the owner after the outcome reports nothing more")
    }

    @Test
    fun `removal mid-run reports cancelled once`() = runTest(main) {
        val owner = ViewModelStore()
        val gate = service.hang(Operation.COMPLETE)
        val results = mutableListOf<Result<ReVerifyResult>>()
        val (host, run) = compose(owner) { results += it }
        toDeciding(run)

        disposeFlow(isChangingConfigurations = false, run.model::cancel, host.stepModels, run.sink, hasOwner = true)
        advanceUntilIdle()
        // The owner is cleared later (the Activity finishes): cancelOnClear finds the run over.
        owner.clear()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, results.size)
        val error = assertIs<DeepIDVException>(results.single().exceptionOrNull())
        assertEquals(DeepIDVException.Kind.CANCELLED, error.kind)
        assertEquals(listOf(Operation.COMPLETE), service.cancelledCalls)
        assertEquals(1, service.completeCalls.size)
        assertIs<ReVerifyPhase.Outcome>(run.model.phase.value)
    }

    @Test
    fun `clearing the owner mid-run reports cancelled once`() = runTest(main) {
        val owner = ViewModelStore()
        service.hang(Operation.COMPLETE)
        val results = mutableListOf<Result<ReVerifyResult>>()
        val (_, run) = compose(owner) { results += it }
        toDeciding(run)

        owner.clear()
        advanceUntilIdle()

        assertEquals(DeepIDVException.Kind.CANCELLED, (results.single().exceptionOrNull() as DeepIDVException).kind)
        assertEquals(listOf(Operation.COMPLETE), service.cancelledCalls)
    }
}
