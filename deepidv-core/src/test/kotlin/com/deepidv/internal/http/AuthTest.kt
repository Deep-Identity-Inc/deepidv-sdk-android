package com.deepidv.internal.http

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AuthTest {

    @Test
    fun `bodyless request carries key and accept only`() {
        val headers = Auth.buildHeaders(apiKey = "sk_test_key")

        assertEquals(2, headers.size)
        assertEquals("sk_test_key", headers["x-api-key"])
        assertEquals("application/json", headers["Accept"])
        assertFalse(headers.containsKey("Content-Type"))
    }

    @Test
    fun `request with a body adds content type`() {
        val headers = Auth.buildHeaders(apiKey = "sk_test_key", hasBody = true)

        assertEquals(3, headers.size)
        assertEquals("application/json", headers["Content-Type"])
    }

    @Test
    fun `api key is passed through verbatim`() {
        val key = "  sk_test with spaces & symbols/+=  "

        assertEquals(key, Auth.buildHeaders(apiKey = key)["x-api-key"])
    }

    @Test
    fun `base and path are joined with exactly one slash`() {
        val expected = "https://api.deepidv.com/v1/upload/presign"

        assertEquals(expected, Auth.buildUrl("https://api.deepidv.com", "/v1/upload/presign"))
        assertEquals(expected, Auth.buildUrl("https://api.deepidv.com", "v1/upload/presign"))
        assertEquals(expected, Auth.buildUrl("https://api.deepidv.com/", "/v1/upload/presign"))
        assertEquals(expected, Auth.buildUrl("https://api.deepidv.com/", "v1/upload/presign"))
    }

    @Test
    fun `only one slash is absorbed from each side`() {
        // A doubled slash is a caller mistake the SDK must not silently repair —
        // rewriting it could point the request at a different resource.
        assertTrue(Auth.buildUrl("https://api.deepidv.com//", "/v1/scan").contains("//v1/scan"))
        assertTrue(Auth.buildUrl("https://api.deepidv.com", "//v1/scan").contains("//v1/scan"))
    }

    @Test
    fun `empty path returns the base`() {
        assertEquals("https://api.deepidv.com", Auth.buildUrl("https://api.deepidv.com", ""))
        assertEquals("https://api.deepidv.com", Auth.buildUrl("https://api.deepidv.com/", ""))
    }

    @Test
    fun `query strings survive the join`() {
        assertEquals(
            "https://api.deepidv.com/v1/sessions?limit=10&cursor=abc",
            Auth.buildUrl("https://api.deepidv.com", "/v1/sessions?limit=10&cursor=abc"),
        )
    }

    @Test
    fun `deep paths are preserved`() {
        assertEquals(
            "https://api.deepidv.com/v1/sessions/abc123/workflow/start",
            Auth.buildUrl("https://api.deepidv.com/", "v1/sessions/abc123/workflow/start"),
        )
    }
}
