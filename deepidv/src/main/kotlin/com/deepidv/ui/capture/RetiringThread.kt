package com.deepidv.ui.capture

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A single worker thread that exits after a few idle seconds, so it never needs shutting down. */
internal fun retiringSingleThread(): ThreadPoolExecutor =
    ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
        allowCoreThreadTimeOut(true)
    }
