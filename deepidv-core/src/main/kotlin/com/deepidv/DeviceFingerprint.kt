package com.deepidv

import android.content.Context
import android.provider.Settings
import com.deepidv.internal.device.FingerprintStore
import com.deepidv.internal.device.NoBackupFileFingerprintStore
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * A stable, opaque per-app, per-device identifier for the anti-cheat check's multi-account linkage
 * (`checkAntiCheat`'s device fingerprint parameter).
 *
 * It is the SHA-256 of a fixed salt, the app's package name and `ANDROID_ID`, formatted as a UUID,
 * so the raw `ANDROID_ID` is never exposed. The package name keeps the value app-scoped on every
 * supported API level, as the iOS keychain value is. When `ANDROID_ID` is unusable (null, blank,
 * or the known-broken value), a random UUID is minted once and kept in a file under
 * `noBackupFilesDir`. That is a file rather than SharedPreferences because Auto Backup includes
 * `shared_prefs/`.
 *
 * Opt-in: the SDK never attaches it automatically. Pass it to `checkAntiCheat` yourself.
 *
 * Lifetime: it survives reinstall of the same app. On API 26+ `ANDROID_ID` is scoped to the app
 * signing key, user and device; on API 24-25 it is per device and user, and the package name in
 * the hash is what makes the value per app. It resets on factory reset and differs per user
 * profile. Treat it as a linkage signal, not security.
 *
 * Privacy: declare "Device or other IDs" with the "Fraud prevention" purpose in your Google Play
 * Data Safety form.
 */
object DeviceFingerprint {
    internal const val SALT = "com.deepidv.device-fingerprint:"
    internal const val BROKEN_ANDROID_ID = "9774d56d682e549c"

    private const val STORE_FILE_NAME = "com.deepidv.device-fingerprint"

    /** Private, so no host code can contend for it by locking the public object. */
    private val lock = Any()

    @Volatile private var cached: String? = null

    /**
     * This app's fingerprint on this device, resolved once per process and cached. Never throws.
     *
     * The first call may read, and on the fallback path write, a small file, so make it off the
     * main thread if that matters to you; later calls return the cached value.
     */
    fun current(context: Context): String {
        cached?.let { return it }
        return synchronized(lock) {
            cached ?: computeCurrent(context).also { cached = it }
        }
    }

    private fun computeCurrent(context: Context): String =
        try {
            val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            // noBackupFilesDir is declared non-null but can be null when the directory cannot be
            // created; File(null, name) would silently resolve against the process's working dir.
            val noBackupDir: File? = context.noBackupFilesDir
            val store = noBackupDir?.let { NoBackupFileFingerprintStore(File(it, STORE_FILE_NAME)) }
            resolve(context.packageName, androidId, store)
        } catch (_: Exception) {
            mintUuid()
        }

    private fun mintUuid(): String = UUID.randomUUID().toString().uppercase(Locale.ROOT)

    /**
     * Derives from [androidId] when it is usable; otherwise reads, or mints and writes, the value
     * in [store]. A null [store] means there is nowhere to persist, so the minted value lasts only
     * for this process.
     */
    internal fun resolve(
        packageName: String,
        androidId: String?,
        store: FingerprintStore?,
        mint: () -> String = ::mintUuid,
    ): String {
        if (!androidId.isNullOrBlank() && androidId != BROKEN_ANDROID_ID) return derive(packageName, androidId)
        if (store == null) return mint()
        val stored = try { store.read() } catch (_: Exception) { null }
        if (!stored.isNullOrBlank()) return stored
        val minted = mint()
        try {
            store.write(minted)
        } catch (_: Exception) {
            // Best-effort persistence: the minted value still holds for this process via the cache.
        }
        return minted
    }

    /** SHA-256 of `SALT + packageName + ":" + androidId`, truncated to 16 bytes and shaped as a v8 UUID. */
    internal fun derive(packageName: String, androidId: String): String {
        val input = "$SALT$packageName:$androidId"
        val h = MessageDigest.getInstance("SHA-256").digest(input.encodeToByteArray()).copyOf(16)
        h[6] = ((h[6].toInt() and 0x0F) or 0x80).toByte() // version 8
        h[8] = ((h[8].toInt() and 0x3F) or 0x80).toByte() // RFC 4122 variant
        val hex = h.joinToString("") { "%02X".format(Locale.ROOT, it) }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
    }
}
