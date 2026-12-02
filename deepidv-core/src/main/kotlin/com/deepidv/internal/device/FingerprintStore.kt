package com.deepidv.internal.device

import java.io.File

/** Persistence seam for [com.deepidv.DeviceFingerprint]'s minted fallback value. */
internal interface FingerprintStore {
    fun read(): String?

    fun write(value: String)
}

/**
 * Stores the value in a plain file, meant to live under `Context.noBackupFilesDir`. A file is used
 * instead of SharedPreferences because `shared_prefs/` is included in Auto Backup, and a restore
 * onto new hardware must read as a new device.
 */
internal class NoBackupFileFingerprintStore(private val file: File) : FingerprintStore {
    override fun read(): String? =
        try {
            if (file.isFile) file.readText(Charsets.UTF_8).trim() else null
        } catch (_: Exception) {
            null
        }

    override fun write(value: String) {
        file.parentFile?.mkdirs()
        file.writeText(value, Charsets.UTF_8)
    }
}
