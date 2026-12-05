package com.deepidv.ui.lifecycle

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FlowHostTest {
    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun reset() = Dispatchers.resetMain()

    @Test fun `a retained model is built once per key`() {
        val host = FlowHost()
        var built = 0
        val a = host.retain("workflow") { built++; Any() }
        val b = host.retain("workflow") { built++; Any() }
        assertSame(a, b)
        assertEquals(1, built)
    }

    @Test fun `dropping a step model cancels its work`() = runTest {
        val store = StepModelStore(backgroundScope)
        var scope: CoroutineScope? = null
        store.obtain("s-0-1") { scope = it; Any() }
        val kept = store.obtain("s-1-2") { Any() }
        store.retainOnly("s-1-2")
        assertFalse(scope!!.isActive)
        assertSame(kept, store.obtain<Any>("s-1-2") { error("rebuilt") })
    }

    @Test fun `a result waits for a host to attach and is delivered once`() {
        val sink = ResultSink<Int>()
        val got = mutableListOf<Result<Int>>()
        sink.deliver(Result.success(7))
        sink.attach { got += it }
        sink.detach()
        sink.attach { got += it }
        assertEquals(listOf(Result.success(7)), got)
    }

    @Test fun `a result goes to the callback attached last`() {
        val sink = ResultSink<Int>()
        val old = mutableListOf<Int>()
        val new = mutableListOf<Int>()
        sink.attach { old += it.getOrThrow() }
        sink.detach()
        sink.attach { new += it.getOrThrow() }
        sink.deliver(Result.success(1))
        assertEquals(emptyList(), old)
        assertEquals(listOf(1), new)
    }

    @Test fun `rotation keeps the run, leaving cancels it`() {
        assertFalse(shouldCancelOnDispose(true, hasOwner = true))
        assertTrue(shouldCancelOnDispose(false, hasOwner = true))
        assertTrue(shouldCancelOnDispose(null, hasOwner = true))
    }

    @Test fun `without a store owner even a configuration change cancels`() = runTest {
        // The host is a plain remember then: lost on rotation and never cleared,
        // so a run left going would be orphaned while the new screen opens another.
        assertTrue(shouldCancelOnDispose(isChangingConfigurations = true, hasOwner = false))
        assertTrue(shouldCancelOnDispose(isChangingConfigurations = false, hasOwner = false))
        assertTrue(shouldCancelOnDispose(isChangingConfigurations = null, hasOwner = false))

        val store = StepModelStore(backgroundScope)
        var cancels = 0
        var stepScope: CoroutineScope? = null
        store.obtain("s") { stepScope = it; Any() }
        disposeFlow(
            isChangingConfigurations = true,
            cancel = { cancels++ },
            stepModels = store,
            sink = ResultSink<Int>(),
            hasOwner = false,
        )
        assertEquals(1, cancels)
        assertFalse(stepScope!!.isActive)
    }

    @Test fun `clearing the host cancels the run and its step models`() {
        val store = ViewModelStore()
        val host = ViewModelProvider.create(store, viewModelFactory { initializer { FlowHost() } })["k", FlowHost::class]
        var cancels = 0
        host.cancelOnClear = { cancels++ }
        var stepScope: CoroutineScope? = null
        host.stepModels.obtain("s") { stepScope = it; Any() }
        store.clear()
        assertEquals(1, cancels)
        assertFalse(stepScope!!.isActive)
    }

    @Test fun `a second result is ignored, attached or buffered`() {
        val buffered = ResultSink<Int>()
        val got = mutableListOf<Int>()
        buffered.deliver(Result.success(1))
        buffered.deliver(Result.success(2))
        buffered.attach { got += it.getOrThrow() }
        buffered.deliver(Result.success(3))
        assertEquals(listOf(1), got)

        val attached = ResultSink<Int>()
        val live = mutableListOf<Int>()
        attached.attach { live += it.getOrThrow() }
        attached.deliver(Result.success(1))
        attached.deliver(Result.success(2))
        attached.detach()
        attached.attach { live += it.getOrThrow() }
        assertEquals(listOf(1), live)
    }

    @Test fun `a sink for one result per attempt passes every result on, in order, buffered or not`() {
        val sink = ResultSink<Int>(oneResult = false)
        val got = mutableListOf<Int>()
        sink.deliver(Result.success(1))
        sink.deliver(Result.success(2))
        sink.attach { got += it.getOrThrow() }
        sink.deliver(Result.success(3))
        sink.detach()
        sink.deliver(Result.success(4))
        sink.attach { got += it.getOrThrow() }
        assertEquals(listOf(1, 2, 3, 4), got)
    }

    @Test fun `a per-attempt sink still reports the cancel on leaving after an earlier attempt reported`() = runTest {
        val store = StepModelStore(backgroundScope)
        val sink = ResultSink<Int>(oneResult = false)
        val received = mutableListOf<Int>()
        sink.attach { received += it.getOrThrow() }
        sink.deliver(Result.success(1)) // the first attempt's verdict
        disposeFlow(
            isChangingConfigurations = false,
            cancel = { sink.deliver(Result.success(2)) }, // the second attempt's CANCELLED
            stepModels = store,
            sink = sink,
            hasOwner = true,
        )
        sink.deliver(Result.success(3)) // nothing reaches the detached callback
        assertEquals(listOf(1, 2), received)
    }

    @Test fun `a per-attempt sink buffers across a rotation and hands every result to the new callback in order`() = runTest {
        val store = StepModelStore(backgroundScope)
        val sink = ResultSink<Int>(oneResult = false)
        val before = mutableListOf<Int>()
        sink.attach { before += it.getOrThrow() }
        var cancels = 0
        disposeFlow(
            isChangingConfigurations = true,
            cancel = { cancels++ },
            stepModels = store,
            sink = sink,
            hasOwner = true,
        )
        sink.deliver(Result.success(1))
        sink.deliver(Result.success(2))
        val after = mutableListOf<Int>()
        sink.attach { after += it.getOrThrow() }
        assertEquals(0, cancels)
        assertEquals(emptyList(), before)
        assertEquals(listOf(1, 2), after)
    }

    @Test fun `leaving for good cancels the run, then drops its step models, then detaches`() = runTest {
        val store = StepModelStore(backgroundScope)
        val sink = ResultSink<Int>()
        val events = mutableListOf<String>()
        var stepScope: CoroutineScope? = null
        store.obtain("s") { stepScope = it; Any() }
        sink.attach { events += "result" }
        disposeFlow(
            isChangingConfigurations = false,
            cancel = {
                events += "cancel"
                assertTrue(stepScope!!.isActive, "step models are dropped after cancel")
                sink.deliver(Result.success(0))
            },
            stepModels = store,
            sink = sink,
            hasOwner = true,
        )
        assertEquals(listOf("cancel", "result"), events)
        assertFalse(stepScope!!.isActive)
        assertEquals("rebuilt", store.obtain<Any>("s") { "rebuilt" }, "the dropped step is built afresh")
    }

    @Test fun `a configuration change neither cancels nor drops step models`() = runTest {
        val store = StepModelStore(backgroundScope)
        val sink = ResultSink<Int>()
        var cancels = 0
        var stepScope: CoroutineScope? = null
        val model = store.obtain("s") { stepScope = it; Any() }
        disposeFlow(
            isChangingConfigurations = true,
            cancel = { cancels++ },
            stepModels = store,
            sink = sink,
            hasOwner = true,
        )
        assertEquals(0, cancels)
        assertTrue(stepScope!!.isActive)
        assertSame(model, store.obtain<Any>("s") { error("rebuilt") })
        val got = mutableListOf<Int>()
        sink.deliver(Result.success(5))
        sink.attach { got += it.getOrThrow() }
        assertEquals(listOf(5), got, "the sink was detached, so the result was buffered")
    }
}
