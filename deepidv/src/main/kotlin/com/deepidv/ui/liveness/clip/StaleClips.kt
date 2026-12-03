package com.deepidv.ui.liveness.clip

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Deletes replay clips a killed process left behind.
 *
 * A clip is a temporary `deepidv-liveness-*.mp4` of the applicant's face in the
 * app's cache. Released encoders delete theirs, but a process killed mid-attempt
 * never gets the chance, and the file would otherwise stay until the system
 * trims the cache. The first encoder a process creates sweeps the leftovers.
 * Only files older than [MAX_AGE_MILLIS] go — far longer than any attempt — so a
 * clip another process of the same app is still recording is never touched.
 */
internal object StaleClips {
    const val PREFIX = "deepidv-liveness-"
    const val SUFFIX = ".mp4"
    const val MAX_AGE_MILLIS = 10 * 60 * 1000L

    private val swept = AtomicBoolean(false)

    /** Sweeps the default temp directory, once per process. Never throws. */
    fun sweepOnce() {
        if (!swept.compareAndSet(false, true)) return
        val dir = System.getProperty("java.io.tmpdir")?.let(::File) ?: return
        sweep(dir, System.currentTimeMillis())
    }

    /** Deletes this SDK's clips in [dir] last modified more than [MAX_AGE_MILLIS] before [nowMillis]. */
    fun sweep(dir: File, nowMillis: Long) {
        try {
            dir.listFiles { file ->
                file.isFile && file.name.startsWith(PREFIX) && file.name.endsWith(SUFFIX) &&
                    nowMillis - file.lastModified() > MAX_AGE_MILLIS
            }?.forEach { it.delete() }
        } catch (_: Exception) {
            // Best-effort: a sweep that cannot read the directory leaves it alone.
        }
    }
}
