package com.deepidv.internal.http

/** Builds the pieces of a request that are identical for every endpoint. */
internal object Auth {

    /**
     * The SDK-managed headers.
     *
     * `Content-Type` is added only when there is a body — sending it on a GET
     * makes some proxies expect a payload that never arrives. The key is passed
     * through verbatim: trimming or re-encoding it would silently turn a
     * mistyped key into a different failure than the server actually reports.
     */
    fun buildHeaders(apiKey: String, hasBody: Boolean = false): Map<String, String> = buildMap {
        put("x-api-key", apiKey)
        put("Accept", "application/json")
        if (hasBody) put("Content-Type", "application/json")
    }

    /**
     * Joins a base URL and a path with exactly one slash between them.
     *
     * One trailing slash on the base and one leading slash on the path are
     * absorbed, so callers never have to know which side carries the separator.
     * Query strings on either side are left untouched.
     */
    fun buildUrl(base: String, path: String): String {
        val cleanBase = base.removeSuffix("/")
        val cleanPath = path.removePrefix("/")
        return if (cleanPath.isEmpty()) cleanBase else "$cleanBase/$cleanPath"
    }

    /**
     * Percent-encodes one path segment.
     *
     * Hand-rolled rather than taken from `URLEncoder`, which encodes for a query
     * string and would turn a space into a `+` in the middle of a path. Only the
     * unreserved set survives; everything else goes out as the UTF-8 bytes it
     * encodes to, so an id carrying a slash can never open a path of its own.
     */
    fun encodePathSegment(segment: String): String = buildString {
        segment.encodeToByteArray().forEach { byte ->
            val char = byte.toInt().toChar()
            if (byte >= 0 && (char.isLetterOrDigit() || char in UNRESERVED_PUNCTUATION)) {
                append(char)
            } else {
                append('%').append(HEX[(byte.toInt() shr 4) and 0xF]).append(HEX[byte.toInt() and 0xF])
            }
        }
    }

    private const val UNRESERVED_PUNCTUATION = "-._~"
    private const val HEX = "0123456789ABCDEF"
}
