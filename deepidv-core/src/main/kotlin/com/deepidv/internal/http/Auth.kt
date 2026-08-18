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
}
