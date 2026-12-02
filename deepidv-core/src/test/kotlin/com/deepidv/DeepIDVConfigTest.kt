package com.deepidv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class DeepIDVConfigTest {

    // iOS: configAppliesDefaultsWhenOnlyApiKeyGiven
    @Test
    fun `api key alone applies every default`() {
        val config = DeepIDVConfig(apiKey = "sk_test_key")

        assertEquals("https://api.deepidv.com", config.baseUrl)
        assertEquals(30.seconds, config.timeout)
        assertEquals(3, config.maxRetries)
        assertEquals(500.milliseconds, config.initialRetryDelay)
        assertEquals(120.seconds, config.uploadTimeout)
        assertEquals(DocumentCamera.FRONT, config.documentCamera)
        assertFalse(config.showsDocumentCaptureIntro)
        assertTrue(config.usesDocumentClassifier)
        assertTrue(config.showsCompletionScreen)
        assertNull(config.language)
    }

    @Test
    fun `defaults equal the published constants`() {
        val config = DeepIDVConfig(apiKey = "sk_test_key")

        assertEquals(DeepIDVConfig.DEFAULT_BASE_URL, config.baseUrl)
        assertEquals(DeepIDVConfig.DEFAULT_TIMEOUT, config.timeout)
        assertEquals(DeepIDVConfig.DEFAULT_MAX_RETRIES, config.maxRetries)
        assertEquals(DeepIDVConfig.DEFAULT_INITIAL_RETRY_DELAY, config.initialRetryDelay)
        assertEquals(DeepIDVConfig.DEFAULT_UPLOAD_TIMEOUT, config.uploadTimeout)
    }

    @Test
    fun `overrides are respected`() {
        val config = DeepIDVConfig(
            apiKey = "sk_test_key",
            baseUrl = "https://staging.deepidv.com",
            timeout = 5.seconds,
            maxRetries = 0,
            initialRetryDelay = 10.milliseconds,
            uploadTimeout = 90.seconds,
            documentCamera = DocumentCamera.BACK,
            showsDocumentCaptureIntro = true,
            usesDocumentClassifier = false,
            showsCompletionScreen = false,
            language = DeepIDVLanguage.FRENCH,
        )

        assertEquals("https://staging.deepidv.com", config.baseUrl)
        assertEquals(5.seconds, config.timeout)
        assertEquals(0, config.maxRetries)
        assertEquals(10.milliseconds, config.initialRetryDelay)
        assertEquals(90.seconds, config.uploadTimeout)
        assertEquals(DocumentCamera.BACK, config.documentCamera)
        assertTrue(config.showsDocumentCaptureIntro)
        assertFalse(config.usesDocumentClassifier)
        assertFalse(config.showsCompletionScreen)
        assertEquals(DeepIDVLanguage.FRENCH, config.language)
    }

    @Test
    fun `language tags are the two-letter codes`() {
        assertEquals(listOf("en", "es", "fr"), DeepIDVLanguage.entries.map { it.tag })
    }

    @Test
    fun `configs compare by value`() {
        val a = DeepIDVConfig(apiKey = "sk_test_key")
        val b = DeepIDVConfig(apiKey = "sk_test_key")
        val c = DeepIDVConfig(apiKey = "sk_other_key")

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
    }

    @Test
    fun `blank api key is rejected`() {
        assertFailsWith<IllegalArgumentException> { DeepIDVConfig(apiKey = "") }
        assertFailsWith<IllegalArgumentException> { DeepIDVConfig(apiKey = "   ") }
    }

    @Test
    fun `malformed base url is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            DeepIDVConfig(apiKey = "sk_test_key", baseUrl = "not a url")
        }
        assertFailsWith<IllegalArgumentException> {
            DeepIDVConfig(apiKey = "sk_test_key", baseUrl = "ftp://api.deepidv.com")
        }
    }

    @Test
    fun `negative retry count is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            DeepIDVConfig(apiKey = "sk_test_key", maxRetries = -1)
        }
    }

    @Test
    fun `non-positive durations are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            DeepIDVConfig(apiKey = "sk_test_key", timeout = 0.seconds)
        }
        assertFailsWith<IllegalArgumentException> {
            DeepIDVConfig(apiKey = "sk_test_key", initialRetryDelay = (-1).seconds)
        }
        assertFailsWith<IllegalArgumentException> {
            DeepIDVConfig(apiKey = "sk_test_key", uploadTimeout = 0.seconds)
        }
    }

    @Test
    fun `toString redacts the api key`() {
        val rendered = DeepIDVConfig(apiKey = "sk_live_super_secret_1234").toString()

        assertFalse(rendered.contains("sk_live_super_secret_1234"))
        assertTrue(rendered.contains("sk_...1234"))
        assertTrue(rendered.contains("https://api.deepidv.com"))
        assertTrue(rendered.contains("documentCamera=FRONT"))
        assertTrue(rendered.contains("language=null"))
    }
}
