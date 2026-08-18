package com.deepidv.internal.http

import kotlin.time.Duration

/**
 * Per-request overrides. Every field falls back to the corresponding
 * [com.deepidv.DeepIDVConfig] value when `null`.
 *
 * [headers] are caller extras such as an idempotency key. They are applied
 * *before* the SDK-managed headers, so `x-api-key`, `Accept` and `Content-Type`
 * can never be overridden from here.
 */
internal data class RequestOptions(
    val timeout: Duration? = null,
    val maxRetries: Int? = null,
    val headers: Map<String, String>? = null,
)
