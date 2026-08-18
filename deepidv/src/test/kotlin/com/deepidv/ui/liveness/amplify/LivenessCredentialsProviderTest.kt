@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.liveness.amplify

import com.amplifyframework.auth.AWSCredentials
import com.amplifyframework.auth.AWSTemporaryCredentials
import com.amplifyframework.core.Consumer
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessSession
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.fail

class LivenessCredentialsProviderTest {

    private fun credentials(expiration: String) = LivenessSession.Credentials(
        accessKeyId = "ASIA123",
        secretAccessKey = "shh",
        sessionToken = "token-abc",
        expiration = expiration,
    )

    private fun vend(expiration: String): AWSTemporaryCredentials {
        var vended: AWSCredentials? = null
        LivenessCredentialsProvider(credentials(expiration)).fetchAWSCredentials(
            Consumer { vended = it },
            Consumer { error -> fail("the provider should never fail: $error") },
        )
        // Temporary, not plain: it is the only shape that carries a session
        // token, and the request signature is rejected without one.
        return assertIs<AWSTemporaryCredentials>(vended)
    }

    @Test
    fun `the vended triple is handed straight through`() {
        val vended = vend("2026-08-18T12:15:00Z")

        assertEquals("ASIA123", vended.accessKeyId)
        assertEquals("shh", vended.secretAccessKey)
        assertEquals("token-abc", vended.sessionToken)
    }

    @Test
    fun `a plain iso timestamp is parsed`() {
        assertEquals(Instant.parse("2026-08-18T12:15:00Z"), vend("2026-08-18T12:15:00Z").expiresAt)
    }

    @Test
    fun `fractional seconds are parsed too`() {
        assertEquals(
            Instant.parse("2026-08-18T12:15:00.123Z"),
            vend("2026-08-18T12:15:00.123Z").expiresAt,
        )
    }

    @Test
    fun `an unreadable expiry falls back to the far future instead of failing`() {
        // The credentials are minted seconds ago and validated server-side, so a
        // timestamp the device cannot read is no reason to refuse the check.
        assertEquals(Instant.MAX, vend("not-a-date").expiresAt)
    }
}
