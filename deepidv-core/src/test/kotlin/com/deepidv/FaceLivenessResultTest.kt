package com.deepidv

import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.liveness.LivenessResultWire
import com.deepidv.internal.models.liveness.toResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.SerializationException

class FaceLivenessResultTest {

    private fun decode(json: String): FaceLivenessResult =
        DeepIDVJson.decodeFromString<LivenessResultWire>(json).toResult()

    @Test
    fun `a passing verdict decodes with its score`() {
        val result = decode("""{"status":"SUCCEEDED","confidence":92.5,"passed":true}""")

        assertEquals(FaceLivenessResult.Status.SUCCEEDED, result.status)
        assertEquals(92.5, result.confidence)
        assertTrue(result.passed)
    }

    @Test
    fun `a completed check that did not pass decodes as a verdict, not an error`() {
        val result = decode("""{"status":"SUCCEEDED","confidence":41.0,"passed":false}""")

        assertEquals(FaceLivenessResult.Status.SUCCEEDED, result.status)
        assertEquals(41.0, result.confidence)
        assertTrue(!result.passed)
    }

    @Test
    fun `an absent confidence decodes as null rather than zero`() {
        val result = decode("""{"status":"IN_PROGRESS","passed":false}""")

        assertEquals(FaceLivenessResult.Status.IN_PROGRESS, result.status)
        assertNull(result.confidence)
    }

    @Test
    fun `a failed session decodes without a score`() {
        val result = decode("""{"status":"FAILED","passed":false}""")

        assertEquals(FaceLivenessResult.Status.FAILED, result.status)
        assertNull(result.confidence)
        assertTrue(!result.passed)
    }

    @Test
    fun `every status maps to the wire value the server sends`() {
        val wire = mapOf(
            "SUCCEEDED" to FaceLivenessResult.Status.SUCCEEDED,
            "IN_PROGRESS" to FaceLivenessResult.Status.IN_PROGRESS,
            "FAILED" to FaceLivenessResult.Status.FAILED,
        )

        wire.forEach { (raw, status) ->
            assertEquals(status, decode("""{"status":"$raw","passed":false}""").status)
        }
    }

    @Test
    fun `a status the sdk has never heard of is a decode failure`() {
        assertFailsWith<SerializationException> {
            decode("""{"status":"PENDING","passed":false}""")
        }
    }

    @Test
    fun `unknown keys on the body are ignored`() {
        val result = decode("""{"status":"SUCCEEDED","confidence":80.0,"passed":true,"future":"x"}""")

        assertEquals(FaceLivenessResult.Status.SUCCEEDED, result.status)
    }
}
