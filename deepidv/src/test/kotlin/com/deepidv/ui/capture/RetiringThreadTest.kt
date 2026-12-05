package com.deepidv.ui.capture

import java.util.concurrent.Callable
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RetiringThreadTest {

    @Test fun `the worker thread is named and is a daemon`() {
        val executor = retiringSingleThread("deepidv-clip")
        val (name, daemon) = executor.submit(Callable { Thread.currentThread().let { it.name to it.isDaemon } })
            .get(5, TimeUnit.SECONDS)
        assertTrue(name.startsWith("deepidv-clip"), name)
        assertTrue(daemon)
    }

    @Test fun `the worker still retires when idle and is never shut down`() {
        val executor = retiringSingleThread("deepidv-clip")
        assertTrue(executor.allowsCoreThreadTimeOut())
        assertEquals(5L, executor.getKeepAliveTime(TimeUnit.SECONDS))
        assertFalse(executor.isShutdown)
    }
}
