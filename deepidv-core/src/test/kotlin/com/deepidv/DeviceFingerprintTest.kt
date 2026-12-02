package com.deepidv

import com.deepidv.internal.device.FingerprintStore
import com.deepidv.internal.device.NoBackupFileFingerprintStore
import java.io.File
import java.util.UUID
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * iOS's `duplicateItemRaceReturnsTheWinnersValue` has no Android analogue: a file write has no
 * duplicate-item error, so there is no first-launch race to resolve.
 */
class DeviceFingerprintTest {
    private companion object {
        const val PKG = "com.example.host"
    }

    private class FakeStore(var stored: String? = null, var failWrites: Boolean = false) : FingerprintStore {
        var writeCount = 0
        override fun read(): String? = stored
        override fun write(value: String) {
            writeCount++
            if (failWrites) throw java.io.IOException("disk full")
            stored = value
        }
    }

    @Test fun `a usable android id yields a stable v8 uuid without touching the store`() {
        val store = FakeStore()
        val a = DeviceFingerprint.resolve(PKG, "abc123", store)
        val b = DeviceFingerprint.resolve(PKG, "abc123", store)
        assertEquals(a, b)
        assertEquals(8, UUID.fromString(a).version())
        assertEquals(a, a.uppercase())
        assertTrue(!a.contains("abc123"))
        assertEquals(0, store.writeCount)
    }

    @Test fun `different android ids yield different fingerprints`() {
        val store = FakeStore()
        assertNotEquals(DeviceFingerprint.resolve(PKG, "abc123", store), DeviceFingerprint.resolve(PKG, "abc124", store))
    }

    @Test fun `the same android id yields different fingerprints in different apps`() {
        // API 24-25: ANDROID_ID is per device, not per signing key, so the package name keeps
        // two deepidv-embedding apps on one device from deriving the same fingerprint.
        val store = FakeStore()
        val a = DeviceFingerprint.resolve("com.example.one", "abc123", store)
        val b = DeviceFingerprint.resolve("com.example.two", "abc123", store)
        assertNotEquals(a, b)
        assertEquals(a, DeviceFingerprint.resolve("com.example.one", "abc123", store))
    }

    @Test fun `derive hashes the salt, package name and android id`() {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest((DeviceFingerprint.SALT + "com.example.host" + ":" + "abc123").encodeToByteArray())
        val expectedPrefix = digest.copyOf(4).joinToString("") { "%02X".format(it) }
        assertTrue(DeviceFingerprint.derive("com.example.host", "abc123").startsWith(expectedPrefix))
    }

    @Test fun `without a store the minted value is returned and nothing is persisted`() {
        assertEquals("MINTED", DeviceFingerprint.resolve(PKG, null, store = null) { "MINTED" })
    }

    @Test fun `the known broken android id falls back to the store`() {
        val store = FakeStore("ABC-123")
        assertEquals("ABC-123", DeviceFingerprint.resolve(PKG, DeviceFingerprint.BROKEN_ANDROID_ID, store))
    }

    @Test fun `a null or blank android id falls back to the store`() {
        // iOS: returnsStoredValueWithoutWriting
        val store = FakeStore("ABC-123")
        assertEquals("ABC-123", DeviceFingerprint.resolve(PKG, null, store))
        assertEquals("ABC-123", DeviceFingerprint.resolve(PKG, "  ", store))
        assertEquals(0, store.writeCount)
    }

    @Test fun `mints a uuid and persists it when absent`() {
        // iOS: mintsAUUIDAndPersistsItWhenAbsent
        val store = FakeStore()
        val v = DeviceFingerprint.resolve(PKG, null, store)
        UUID.fromString(v)
        assertEquals(v, store.stored)
    }

    @Test fun `returns the minted value even when the write fails`() {
        // iOS: returnsTheMintedValueEvenWhenTheWriteFails
        val store = FakeStore(failWrites = true)
        val v = DeviceFingerprint.resolve(PKG, null, store)
        UUID.fromString(v)
        assertNull(store.stored)
    }

    @Test fun `a blank stored value is re-minted`() {
        // iOS: reMintsWhenStoredDataIsNotUTF8
        val store = FakeStore("  ")
        val v = DeviceFingerprint.resolve(PKG, null, store) { "MINTED" }
        assertEquals("MINTED", v)
        assertEquals("MINTED", store.stored)
    }

    @Test fun `the no-backup file store overwrites atomically and leaves no temp file`() {
        val dir = createTempDirectory().toFile()
        try {
            val store = NoBackupFileFingerprintStore(File(dir, "fp"))
            store.write("FIRST")
            store.write("SECOND")
            assertEquals("SECOND", store.read())
            assertEquals(listOf("fp"), dir.list()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `the no-backup file store round-trips`() {
        val dir = createTempDirectory().toFile()
        try {
            val store = NoBackupFileFingerprintStore(File(dir, "sub/fp"))
            assertNull(store.read())
            store.write("XYZ")
            assertEquals("XYZ", store.read())
        } finally {
            dir.deleteRecursively()
        }
    }
}
