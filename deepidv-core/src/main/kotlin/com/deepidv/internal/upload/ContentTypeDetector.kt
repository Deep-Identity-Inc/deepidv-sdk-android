package com.deepidv.internal.upload

import com.deepidv.DeepIDVException

/**
 * Identifies an image from its leading magic bytes.
 *
 * Only the two formats the verification pipeline accepts are recognised —
 * trusting a caller-supplied MIME type would let a mislabelled file through to
 * a presigned URL that S3 then refuses.
 */
internal fun detectContentType(bytes: ByteArray): String {
    if (bytes.size < 4) {
        throw DeepIDVException.validation(
            "File is too small to detect content type (minimum 4 bytes).",
        )
    }
    if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
        return "image/jpeg"
    }
    if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
    ) {
        return "image/png"
    }
    throw DeepIDVException.validation("Unsupported image format. Accepted formats: JPEG, PNG.")
}
