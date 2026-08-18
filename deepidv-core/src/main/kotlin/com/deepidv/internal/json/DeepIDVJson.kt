package com.deepidv.internal.json

import kotlinx.serialization.json.Json

/**
 * The one JSON configuration the whole SDK encodes and decodes with.
 *
 * - `ignoreUnknownKeys`: the backend adds response fields without a major
 *   version bump, and an SDK that throws on a field it has never heard of would
 *   break every host on the next deploy.
 * - `explicitNulls = false`: an absent optional is omitted rather than sent as
 *   `null`, which is what the request schemas expect.
 * - `coerceInputValues`: a `null` where the schema declares a non-null default
 *   falls back to that default instead of failing the whole response.
 * - `encodeDefaults = false`: request bodies stay minimal.
 */
internal val DeepIDVJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = false
}
