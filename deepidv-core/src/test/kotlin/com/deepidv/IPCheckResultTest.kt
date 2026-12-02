package com.deepidv

import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.igaming.IPCheckResultWire
import com.deepidv.internal.models.igaming.toIPCheckResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun decode(json: String): IPCheckResult =
    DeepIDVJson.decodeFromString<IPCheckResultWire>(json).toIPCheckResult()

class IPCheckResultTest {

    // iOS: decodesVerdictActionAndNullEscalation
    @Test
    fun `verdict, action and a null escalation decode`() {
        val result = decode(
            """{"verdict":"CLEAR","action":"allow","evidence":{"country":"CA"},"escalation":null}""",
        )
        assertEquals(IPCheckResult.Verdict.Clear, result.verdict)
        assertEquals("allow", result.action)
        assertEquals(mapOf("country" to "CA"), result.evidence)
        assertNull(result.escalation)
    }

    // iOS: decodesAllVerdictsIncludingUnknown
    @Test
    fun `every verdict decodes, including an unknown one`() {
        assertEquals(
            IPCheckResult.Verdict.Hit,
            decode("""{"verdict":"HIT","action":"block","evidence":{}}""").verdict,
        )
        assertEquals(
            IPCheckResult.Verdict.Unavailable,
            decode("""{"verdict":"UNAVAILABLE","action":"allow","evidence":{}}""").verdict,
        )
        assertEquals(
            IPCheckResult.Verdict.Unknown("MAYBE"),
            decode("""{"verdict":"MAYBE","action":"allow","evidence":{}}""").verdict,
        )
    }

    // iOS: stringifiesNonStringEvidenceValues
    @Test
    fun `non-string evidence values are stringified`() {
        val result = decode(
            """{"verdict":"HIT","action":"block","evidence":{"vpn":true,"score":87,"latency":1.5,"note":null,"nested":{"a":1}}}""",
        )
        assertEquals("true", result.evidence["vpn"])
        assertEquals("87", result.evidence["score"])
        assertEquals("1.5", result.evidence["latency"])
        assertEquals("null", result.evidence["note"])
        assertEquals("<unsupported>", result.evidence["nested"])
    }

    // iOS: decodesEscalationWhenPresent
    @Test
    fun `an escalation decodes when present`() {
        val result = decode(
            """{"verdict":"HIT","action":"manual-review","evidence":{},"escalation":{"decision":"ESCALATE","type":"vpn","reason":"datacenter ip"}}""",
        )
        assertEquals("ESCALATE", result.escalation?.decision)
        assertEquals("vpn", result.escalation?.type)
        assertEquals("datacenter ip", result.escalation?.reason)
    }

    // iOS: toleratesAbsentEvidenceKey
    @Test
    fun `an absent evidence key decodes as an empty map`() {
        val result = decode("""{"verdict":"UNAVAILABLE","action":"allow"}""")
        assertTrue(result.evidence.isEmpty())
    }
}
