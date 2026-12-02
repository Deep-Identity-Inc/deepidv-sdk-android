package com.deepidv

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Configuration for a [DeepIDVClient].
 *
 * Every field is a `val`: a client's configuration is fixed once it is built, so
 * a request can never observe a half-updated config. Construct a new instance to
 * change anything.
 *
 * Invalid values are programmer errors, not runtime failures, so they surface as
 * [IllegalArgumentException] from the constructor rather than as a
 * [DeepIDVException].
 *
 * @param apiKey sent as the `x-api-key` header on every request. Must be non-blank.
 * @param baseUrl API root. One trailing slash is tolerated and normalized away
 *   when paths are joined.
 * @param timeout per-attempt timeout for API requests — every retry attempt gets
 *   this full window.
 * @param maxRetries retries *excluding* the initial attempt, so an operation runs
 *   at most `maxRetries + 1` times.
 * @param initialRetryDelay base of the exponential backoff window.
 * @param uploadTimeout per-attempt timeout for S3 uploads, kept separate from
 *   [timeout] because uploads are far larger than API calls.
 */
data class DeepIDVConfig(
    val apiKey: String,
    val baseUrl: String = DEFAULT_BASE_URL,
    val timeout: Duration = DEFAULT_TIMEOUT,
    val maxRetries: Int = DEFAULT_MAX_RETRIES,
    val initialRetryDelay: Duration = DEFAULT_INITIAL_RETRY_DELAY,
    val uploadTimeout: Duration = DEFAULT_UPLOAD_TIMEOUT,
    val documentCamera: DocumentCamera = DocumentCamera.FRONT,
    val showsDocumentCaptureIntro: Boolean = false,
    val usesDocumentClassifier: Boolean = true,
    val showsCompletionScreen: Boolean = true,
    val language: DeepIDVLanguage? = null,
) {
    init {
        require(apiKey.isNotBlank()) { "apiKey must not be blank." }
        require(baseUrl.toHttpUrlOrNull() != null) { "baseUrl is not a valid HTTP(S) URL: $baseUrl" }
        require(maxRetries >= 0) { "maxRetries must be zero or greater, was $maxRetries." }
        require(timeout.isPositive()) { "timeout must be positive, was $timeout." }
        require(initialRetryDelay.isPositive()) {
            "initialRetryDelay must be positive, was $initialRetryDelay."
        }
        require(uploadTimeout.isPositive()) { "uploadTimeout must be positive, was $uploadTimeout." }
    }

    /**
     * Renders the config with the API key redacted. Overridden because the
     * generated `toString` would print the raw key into any log line, crash
     * report or debugger frame that touches a config.
     */
    override fun toString(): String =
        "DeepIDVConfig(" +
                "apiKey=${redactApiKey(apiKey)}, " +
                "baseUrl=$baseUrl, " +
                "timeout=$timeout, " +
                "maxRetries=$maxRetries, " +
                "initialRetryDelay=$initialRetryDelay, " +
                "uploadTimeout=$uploadTimeout, " +
                "documentCamera=$documentCamera, " +
                "showsDocumentCaptureIntro=$showsDocumentCaptureIntro, " +
                "usesDocumentClassifier=$usesDocumentClassifier, " +
                "showsCompletionScreen=$showsCompletionScreen, " +
                "language=$language" +
                ")"

    companion object {
        /** Default API base URL. */
        const val DEFAULT_BASE_URL: String = "https://api.deepidv.com"

        /** Default per-attempt request timeout. */
        val DEFAULT_TIMEOUT: Duration = 30.seconds

        /** Default number of retries, not counting the initial attempt. */
        const val DEFAULT_MAX_RETRIES: Int = 3

        /** Default backoff base for the first retry. */
        val DEFAULT_INITIAL_RETRY_DELAY: Duration = 500.milliseconds

        /** Default per-attempt timeout for S3 uploads. */
        val DEFAULT_UPLOAD_TIMEOUT: Duration = 120.seconds
    }
}
