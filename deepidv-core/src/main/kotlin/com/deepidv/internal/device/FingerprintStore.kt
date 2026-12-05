package com.deepidv.internal.device

import java.io.File
import java.io.IOException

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

    /**
     * Writes a temp file in the same directory, then renames it over [file], so a crash mid-write
     * can never leave a torn value that would read back as a different device.
     */
    override fun write(value: String) {
        val dir = file.absoluteFile.parentFile ?: throw IOException("No parent directory for ${file.path}")
        dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        try {
            tmp.writeText(value, Charsets.UTF_8)
            if (!tmp.renameTo(file)) throw IOException("Could not rename ${tmp.path} to ${file.path}")
        } finally {
            tmp.delete()
        }
    }
}
