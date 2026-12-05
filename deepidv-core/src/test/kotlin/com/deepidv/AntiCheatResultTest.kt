package com.deepidv

import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.igaming.AntiCheatResultWire
import com.deepidv.internal.models.igaming.toAntiCheatResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun decode(json: String): AntiCheatResult =
    DeepIDVJson.decodeFromString<AntiCheatResultWire>(json).toAntiCheatResult()

class AntiCheatResultTest {

    // iOS: decodesKnownVerdictsAndActions
    @Test
    fun `known verdicts and actions decode to their typed cases`() {
        val result = decode("""{"verdict":"DUPLICATE","action":"manual-review"}""")
        assertEquals(AntiCheatResult.Verdict.Duplicate, result.verdict)
        assertEquals(AntiCheatResult.Action.ManualReview, result.action)

        assertEquals(
            AntiCheatResult.Verdict.Unique,
            decode("""{"verdict":"UNIQUE","action":"allow"}""").verdict,
        )
        assertEquals(
            AntiCheatResult.Verdict.Unavailable,
            decode("""{"verdict":"UNAVAILABLE","action":"allow"}""").verdict,
        )
        assertEquals(
            AntiCheatResult.Verdict.SelfExclusion,
            decode("""{"verdict":"SELF_EXCLUSION","action":"block"}""").verdict,
        )
        assertEquals(
            AntiCheatResult.Action.Allow,
            decode("""{"verdict":"UNIQUE","action":"allow"}""").action,
        )
        assertEquals(
            AntiCheatResult.Action.Flag,
            decode("""{"verdict":"UNIQUE","action":"flag"}""").action,
        )
        assertEquals(
            AntiCheatResult.Action.Block,
            decode("""{"verdict":"UNIQUE","action":"block"}""").action,
        )
    }

    // iOS: unknownWireValuesFoldIntoUnknownCases
    @Test
    fun `unknown wire values fold into the unknown cases`() {
        val result = decode("""{"verdict":"MAYBE","action":"quarantine"}""")
        assertEquals(AntiCheatResult.Verdict.Unknown("MAYBE"), result.verdict)
        assertEquals(AntiCheatResult.Action.Unknown("quarantine"), result.action)
    }

    // iOS: isDuplicateCoversDuplicateAndSelfExclusion
    @Test
    fun `isDuplicate covers duplicate and self-exclusion`() {
        assertTrue(decode("""{"verdict":"DUPLICATE","action":"flag"}""").isDuplicate)
        assertTrue(decode("""{"verdict":"SELF_EXCLUSION","action":"block"}""").isDuplicate)
        assertFalse(decode("""{"verdict":"UNIQUE","action":"allow"}""").isDuplicate)
        assertFalse(decode("""{"verdict":"UNAVAILABLE","action":"allow"}""").isDuplicate)
    }

    // iOS: isBlockedOnlyForBlockAction
    @Test
    fun `isBlocked is true only for the block action`() {
        assertTrue(decode("""{"verdict":"DUPLICATE","action":"block"}""").isBlocked)
        assertFalse(decode("""{"verdict":"DUPLICATE","action":"manual-review"}""").isBlocked)
    }
}
