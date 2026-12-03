package com.deepidv.ui.liveness.clip

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StaleClipsTest {

    private val now = 10_000_000L

    private fun dir(): File = Files.createTempDirectory("stale-clips").toFile()

    private fun File.file(name: String, ageMillis: Long): File =
        File(this, name).apply {
            writeBytes(byteArrayOf(1))
            setLastModified(now - ageMillis)
        }

    @Test fun `an old clip left by a killed process is deleted`() {
        val dir = dir()
        val stale = dir.file("deepidv-liveness-123.mp4", StaleClips.MAX_AGE_MILLIS + 1)
        StaleClips.sweep(dir, now)
        assertFalse(stale.exists())
    }

    @Test fun `a clip that may still be recording is kept`() {
        val dir = dir()
        val fresh = dir.file("deepidv-liveness-456.mp4", 1_000)
        StaleClips.sweep(dir, now)
        assertTrue(fresh.exists())
    }

    @Test fun `files that are not ours are never touched`() {
        val dir = dir()
        val other = dir.file("host-video.mp4", StaleClips.MAX_AGE_MILLIS * 10)
        val similar = dir.file("deepidv-liveness-1.txt", StaleClips.MAX_AGE_MILLIS * 10)
        StaleClips.sweep(dir, now)
        assertTrue(other.exists())
        assertTrue(similar.exists())
    }

    @Test fun `a missing directory is not an error`() {
        StaleClips.sweep(File(dir(), "absent"), now)
    }
}
