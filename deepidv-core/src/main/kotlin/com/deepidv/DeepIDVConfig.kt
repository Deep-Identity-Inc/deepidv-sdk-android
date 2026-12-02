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
 * @param documentCamera camera used by the document-capture screens. Defaults to
 *   [DocumentCamera.FRONT], for kiosks and tablets where the user holds the ID up
 *   to the screen; use [DocumentCamera.BACK] on a phone pointed at the ID.
 * @param showsDocumentCaptureIntro whether the document-capture screens show the
 *   short framing-tips intro before opening the camera. Defaults to `false`: the
 *   camera screen gives its own instructions.
 * @param usesDocumentClassifier whether ID card capture in workflow sessions uses
 *   deepidv's document classifier when it is available, to recognise the card,
 *   catch one held upside down and hold off on health cards. Defaults to `true`.
 *   With it off, or when the classifier isn't available, capture uses on-device
 *   checks only.
 * @param showsCompletionScreen whether a submitted workflow run ends on a short
 *   thank-you screen before `DeepIDVWorkflowScreen` reports its result. The
 *   screen is the same whatever the decision, so it never tells the user whether
 *   they passed; your app gets the decision in the result. It closes on its own
 *   after a moment, or with its Done button. Defaults to `true`; turn it off to
 *   go straight back to your app.
 * @param language the language of the SDK's screens. `null` (the default) follows
 *   the device: the first of the user's preferred languages the SDK has, or
 *   English. Set it to match an app with its own language setting.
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
