package com.deepidv.classifier

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanIdTest {

    // iOS: isTheSessionIDPlusSixRandomCharacters
    @Test
    fun `is the session id plus six random characters`() {
        val id = ScanId.make(sessionId = "3f2a9c1e-0000-4000-8000-000000000001", random = "a1b2c3")
        assertEquals("3f2a9c1e-0000-4000-8000-000000000001-a1b2c3", id)
        assertTrue(ScanId.isValid(id))
    }

    // iOS: dropsCharactersTheClassifierRefusesAndShortensToFit
    @Test
    fun `drops characters the classifier refuses and shortens to fit`() {
        assertEquals("sess1x-abcdef", ScanId.make(sessionId = "sess_1/x", random = "abcdef"))
        val long = ScanId.make(sessionId = "a".repeat(100), random = "abcdef")
        assertEquals(ScanId.MAX_LENGTH, long.length)
        assertTrue(long.endsWith("-abcdef"))
        assertEquals("scan-abcdef", ScanId.make(sessionId = "__", random = "abcdef"))
    }

    // iOS: theRandomPartIsBase36
    @Test
    fun `the random part is base36`() {
        val random = ScanId.randomBase36()
        assertEquals(ScanId.RANDOM_LENGTH, random.length)
        assertTrue(random.all { it in '0'..'9' || it in 'a'..'z' }, random)
        assertTrue(ScanId.isValid(ScanId.make(sessionId = "s")))
    }

    // iOS: validityFollowsThePattern
    @Test
    fun `validity follows the pattern`() {
        assertFalse(ScanId.isValid("short"))
        assertFalse(ScanId.isValid("has space-abc"))
        assertFalse(ScanId.isValid("a".repeat(65)))
    }

    // iOS: groupsHaveTheirWireNames
    @Test
    fun `groups have their wire names`() {
        assertEquals(
            listOf("dl", "passport", "national", "pr", "military", "firearm"),
            DocumentGroup.entries.map { it.wireValue },
        )
    }
}
