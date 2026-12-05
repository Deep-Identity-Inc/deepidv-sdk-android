package com.deepidv

import android.content.ContentResolver
import android.net.Uri
import java.io.IOException
import java.io.InputStream
import kotlin.io.encoding.Base64

/**
 * The accepted shapes of a file handed to the SDK.
 *
 * An explicit hierarchy rather than a `String` the SDK has to guess about: the
 * caller states what it holds, and resolving it to bytes is a plain `when` with
 * no heuristics.
 *
 * None of these carry a `Context` — [ContentUri] brings its own
 * [ContentResolver] — so a client can be built and used from anywhere.
 */
sealed class FileInput {
    /** Raw bytes, ready to upload as-is. */
    class Bytes(val bytes: ByteArray) : FileInput()

    /** A file on disk, read at upload time. */
    class File(val file: java.io.File) : FileInput()

    /**
     * A `content://` URI plus the resolver that can open it — typically what the
     * photo picker or SAF hands back.
     */
    class ContentUri(val uri: Uri, val contentResolver: ContentResolver) : FileInput()

    /** Either raw base64 or a `data:<mime>;base64,…` data URL. */
    class Base64(val encoded: String) : FileInput()
}

/**
 * The largest payload the generic presign contract will sign for. Checked
 * client-side by [requirePresignable] so an oversized file fails before any
 * request rather than after a full upload attempt.
 */
internal const val MAX_UPLOAD_BYTES: Int = 15 * 1024 * 1024

/**
 * Resolves an input to raw bytes.
 *
 * Runs before any network I/O, so every caller-input problem — unreadable file,
 * revoked URI permission, malformed base64, empty payload —
 * surfaces as a non-retryable validation error without a request being sent.
 */
internal fun FileInput.normalize(): ByteArray {
    val bytes = when (this) {
        is FileInput.Bytes -> bytes
        is FileInput.File -> readFile(file)
        is FileInput.ContentUri -> readContentUri(uri, contentResolver)
        is FileInput.Base64 -> decodeBase64(encoded)
    }
    if (bytes.isEmpty()) {
        throw DeepIDVException.validation("File is empty.")
    }
    return bytes
}

/**
 * Enforces the presign size cap, returning the receiver unchanged when it fits.
 *
 * Only the generic presign path calls this; session uploads, liveness frames and
 * anti-cheat images are uncapped on the client, matching the server.
 */
internal fun ByteArray.requirePresignable(): ByteArray {
    if (size > MAX_UPLOAD_BYTES) {
        throw DeepIDVException.validation("File exceeds the 15 MiB upload limit")
    }
    return this
}

private fun readFile(file: java.io.File): ByteArray =
    try {
        file.readBytes()
    } catch (e: IOException) {
        throw DeepIDVException.validation("Unable to read file at ${file.path}.", cause = e)
    } catch (e: SecurityException) {
        throw DeepIDVException.validation("Unable to read file at ${file.path}.", cause = e)
    }

private fun readContentUri(uri: Uri, contentResolver: ContentResolver): ByteArray {
    val stream = try {
        contentResolver.openInputStream(uri)
    } catch (e: IOException) {
        throw DeepIDVException.validation("Unable to open content URI $uri.", cause = e)
    } catch (e: SecurityException) {
        throw DeepIDVException.validation("Unable to open content URI $uri.", cause = e)
    }
    return readStream(stream, "content URI $uri")
}

/**
 * Drains [stream], or fails validation if there is nothing to drain.
 *
 * Split out from [readContentUri] because the resolver call is the one line that
 * needs the Android framework — everything the SDK actually decides happens here.
 */
internal fun readStream(stream: InputStream?, source: String): ByteArray {
    if (stream == null) {
        throw DeepIDVException.validation("Unable to open $source.")
    }
    return try {
        stream.use { it.readBytes() }
    } catch (e: IOException) {
        throw DeepIDVException.validation("Unable to read $source.", cause = e)
    }
}

/**
 * Decodes base64, tolerating a `data:<mime>;base64,` prefix.
 *
 * Uses the Kotlin stdlib codec rather than `android.util.Base64` so the same
 * implementation runs on every supported API level and under plain JVM tests.
 */
internal fun decodeBase64(encoded: String): ByteArray {
    val payload = stripDataUrlPrefix(encoded).filterNot { it.isWhitespace() }
    return try {
        Base64.Default.decode(payload)
    } catch (e: IllegalArgumentException) {
        throw DeepIDVException.validation("Input is not valid base64-encoded data.", cause = e)
    }
}

/** Returns the base64 payload of a data URL, or [encoded] unchanged if it is not one. */
private fun stripDataUrlPrefix(encoded: String): String {
    if (!encoded.startsWith("data:")) return encoded
    val comma = encoded.indexOf(',')
    return if (comma < 0) encoded else encoded.substring(comma + 1)
}
