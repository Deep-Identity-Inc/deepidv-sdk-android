@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv

import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.LivenessSessionWire
import com.deepidv.internal.models.toSession
import kotlin.test.Test
import kotlin.test.assertEquals

class LivenessSessionTest {

    private val body = """
        {
          "liveness_session_id": "sess-123",
          "region": "us-east-1",
          "credentials": {
            "access_key_id": "ASIA123",
            "secret_access_key": "shh",
            "session_token": "token-abc",
            "expiration": "2026-08-18T12:15:00.123Z"
          },
          "expires_at": "2026-08-18T12:15:00.123Z"
        }
    """.trimIndent()

    @Test
    fun `every snake case field lands on its camel case property`() {
        val session = DeepIDVJson.decodeFromString<LivenessSessionWire>(body).toSession()

        assertEquals("sess-123", session.livenessSessionId)
        assertEquals("us-east-1", session.region)
        assertEquals("ASIA123", session.credentials.accessKeyId)
        assertEquals("shh", session.credentials.secretAccessKey)
        assertEquals("token-abc", session.credentials.sessionToken)
        assertEquals("2026-08-18T12:15:00.123Z", session.credentials.expiration)
        assertEquals("2026-08-18T12:15:00.123Z", session.expiresAt)
    }

    @Test
    fun `the expiry strings are kept exactly as they arrived`() {
        val session = DeepIDVJson.decodeFromString<LivenessSessionWire>(body).toSession()

        // Nothing here reformats or reinterprets them: the backend is the
        // authority on expiry, and a device clock is in no position to argue.
        assertEquals(session.expiresAt, session.credentials.expiration)
        assertEquals("2026-08-18T12:15:00.123Z", session.expiresAt)
    }
}
