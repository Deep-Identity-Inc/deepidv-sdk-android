package com.deepidv

import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpTransport
import com.deepidv.internal.http.OkHttpTransport
import com.deepidv.internal.upload.FileUploader

/**
 * Build with your API key - or a full [DeepIDVConfig] - and hold onto it;
 * it is immutable, takes no `Context`, and is safe to share across coroutines.
 *
 * ```kotlin
 * val client = DeepIDVClient(apiKey = "sk_live_…")
 * ```
 */
class DeepIDVClient internal constructor(
    /** The resolved configuration backing this client, with defaults applied. */
    val config: DeepIDVConfig,
    /**
     * The transport the whole networking stack is built on. Held on the instance
     * so the feature services constructed below share it — and so tests can drive
     * those services against a stub rather than a live socket.
     */
    internal val transport: HttpTransport,
) {

    /** Creates a client with default configuration and the given API key. */
    constructor(apiKey: String) : this(DeepIDVConfig(apiKey = apiKey))

    /** Creates a client from a fully-specified configuration. */
    constructor(config: DeepIDVConfig) : this(config, OkHttpTransport())

    /** Builds an API client bound to this client's config and transport. */
    internal fun makeApiClient(): ApiClient = ApiClient(config = config, transport = transport)

    /** Builds a file uploader bound to this client's config and transport. */
    internal fun makeFileUploader(): FileUploader = FileUploader(
        config = config,
        apiClient = makeApiClient(),
        transport = transport,
    )
}
