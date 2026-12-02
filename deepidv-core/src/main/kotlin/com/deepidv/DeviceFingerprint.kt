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
 * A stable, opaque per-device identifier for the anti-cheat check's multi-account linkage
 * (`checkAntiCheat`'s device fingerprint parameter).
 *
 * It is the SHA-256 of a fixed salt plus `ANDROID_ID`, formatted as a UUID, so the raw
 * `ANDROID_ID` is never exposed. When `ANDROID_ID` is unusable (null, blank, or the known-broken
 * value), a random UUID is minted once and kept in a file under `noBackupFilesDir`. That is a file
 * rather than SharedPreferences because Auto Backup includes `shared_prefs/`.
 *
 * Opt-in: the SDK never attaches it automatically. Pass it to `checkAntiCheat` yourself.
 *
 * Lifetime: it survives reinstall of the same-signed app, because `ANDROID_ID` is scoped to the
 * app signing key, user and device. It resets on factory reset and differs per user profile. Treat
 * it as a linkage signal, not security.
 *
 * Privacy: declare "Device or other IDs" with the "Fraud prevention" purpose in your Google Play
 * Data Safety form.
 */
object DeviceFingerprint {
    internal const val SALT = "com.deepidv.device-fingerprint:"
    internal const val BROKEN_ANDROID_ID = "9774d56d682e549c"

    @Volatile private var cached: String? = null

    /** The device's fingerprint, resolved once per process and cached. Never throws. */
    fun current(context: Context): String {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: computeCurrent(context).also { cached = it }
        }
    }

    private fun computeCurrent(context: Context): String =
        try {
            val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            val store = NoBackupFileFingerprintStore(File(context.noBackupFilesDir, "com.deepidv.device-fingerprint"))
            resolve(androidId, store)
        } catch (_: Exception) {
            mintUuid()
        }

    private fun mintUuid(): String = UUID.randomUUID().toString().uppercase(Locale.ROOT)

    internal fun resolve(
        androidId: String?,
        store: FingerprintStore,
        mint: () -> String = ::mintUuid,
    ): String {
        if (!androidId.isNullOrBlank() && androidId != BROKEN_ANDROID_ID) return derive(androidId)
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

    internal fun derive(androidId: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest((SALT + androidId).encodeToByteArray()).copyOf(16)
        h[6] = ((h[6].toInt() and 0x0F) or 0x80).toByte() // version 8
        h[8] = ((h[8].toInt() and 0x3F) or 0x80).toByte() // RFC 4122 variant
        val hex = h.joinToString("") { "%02X".format(Locale.ROOT, it) }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
    }
}
