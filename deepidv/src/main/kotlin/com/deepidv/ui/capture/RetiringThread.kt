package com.deepidv.ui.capture

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * A single worker thread that exits after a few idle seconds, so it never needs
 * shutting down. The thread is named [name] (so it reads in a trace or an ANR
 * dump) and is a daemon, so a queued task never keeps a JVM alive.
 */
internal fun retiringSingleThread(name: String): ThreadPoolExecutor =
    ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread(task, name).apply { isDaemon = true }
    }.apply {
        allowCoreThreadTimeOut(true)
    }
