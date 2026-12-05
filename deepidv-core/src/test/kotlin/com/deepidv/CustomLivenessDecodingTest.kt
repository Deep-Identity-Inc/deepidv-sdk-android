package com.deepidv

import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.liveness.CustomLivenessStartWire
import com.deepidv.internal.models.liveness.LivenessUploadUrlsWire
import com.deepidv.internal.models.liveness.toSession
import com.deepidv.internal.models.liveness.toUrls
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun decodeSession(json: String): CustomLivenessSession =
    DeepIDVJson.decodeFromString<CustomLivenessStartWire>(json).toSession()

private fun decodeUrls(json: String): LivenessUploadUrls =
    DeepIDVJson.decodeFromString<LivenessUploadUrlsWire>(json).toUrls()

class CustomLivenessDecodingTest {

    // iOS: startDecodesLightScriptWithColorSteps
    @Test
    fun `a light script decodes with its colour steps`() {
        val session = decodeSession(
            """
            {"liveness_session_id":"lv-2",
             "script":{"challengeType":"FaceMovementAndLightChallenge","durationMs":4000,
                       "steps":[{"kind":"move-closer","atMs":0},
                                {"kind":"color","atMs":1500,"color":"#FF0000"},
                                {"kind":"color","atMs":2500,"color":"#00FF00"}]}}
            """,
        )

        assertEquals("lv-2", session.livenessSessionId)
        assertEquals(ChallengeType.FACE_MOVEMENT_AND_LIGHT, session.script.challengeType)
        assertEquals(
            listOf(
                ChallengeStep("move-closer", 0),
                ChallengeStep("color", 1500, "#FF0000"),
                ChallengeStep("color", 2500, "#00FF00"),
            ),
            session.script.steps,
        )
    }

    // iOS: startDecodesMovementScriptDirectly
    @Test
    fun `a movement script decodes`() {
        val session = decodeSession(
            """
            {"liveness_session_id":"lv-1",
             "script":{"challengeType":"FaceMovementChallenge","durationMs":4000,
                       "steps":[{"kind":"move-closer","atMs":0}]}}
            """,
        )

        assertEquals("lv-1", session.livenessSessionId)
        assertEquals(ChallengeType.FACE_MOVEMENT, session.script.challengeType)
        assertEquals(4000, session.script.durationMs)
        assertEquals(listOf(ChallengeStep("move-closer", 0)), session.script.steps)
        assertNull(session.script.steps.single().color)
    }

    // iOS: uploadURLsDecodeWithoutClip, uploadURLsDecodeWithClip
    @Test
    fun `upload urls decode with and without a clip`() {
        val withoutClip = decodeUrls(
            """
            {"frame_upload_urls":["https://s3.test/f0","https://s3.test/f1","https://s3.test/f2"],
             "frame_keys":["k/frame_0.jpg","k/frame_1.jpg","k/frame_2.jpg"],
             "timeline_upload_url":"https://s3.test/t","timeline_key":"k/timeline.json"}
            """,
        )
        assertEquals(
            listOf("https://s3.test/f0", "https://s3.test/f1", "https://s3.test/f2"),
            withoutClip.frameUploadUrls,
        )
        assertEquals(3, withoutClip.frameKeys.size)
        assertEquals("https://s3.test/t", withoutClip.timelineUploadUrl)
        assertEquals("k/timeline.json", withoutClip.timelineKey)
        assertNull(withoutClip.clipUploadUrl)
        assertNull(withoutClip.clipKey)

        val withClip = decodeUrls(
            """
            {"frame_upload_urls":["https://s3.test/f0","https://s3.test/f1","https://s3.test/f2"],
             "frame_keys":["k/frame_0.jpg","k/frame_1.jpg","k/frame_2.jpg"],
             "timeline_upload_url":"https://s3.test/t","timeline_key":"k/timeline.json",
             "clip_upload_url":"https://s3.test/c","clip_key":"k/clip.mp4"}
            """,
        )
        assertEquals("https://s3.test/c", withClip.clipUploadUrl)
        assertEquals("k/clip.mp4", withClip.clipKey)
    }

    // iOS: ChallengeType is a closed Decodable enum, so an unknown raw value fails the decode
    @Test
    fun `an unknown challenge type is a decode failure`() {
        val error = assertFailsWith<DeepIDVException> {
            decodeSession(
                """
                {"liveness_session_id":"lv-3",
                 "script":{"challengeType":"SomethingElse","durationMs":4000,"steps":[]}}
                """,
            )
        }

        assertEquals(DeepIDVException.Kind.API, error.kind)
        assertTrue(error.message.contains("SomethingElse"), error.message)
    }
}
