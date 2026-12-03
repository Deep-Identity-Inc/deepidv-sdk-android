package com.deepidv.classifier

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FrameLogTest {
    private fun judged(id: String = "ca_on_dl", confidence: Double = 0.7) = ScanDecision(
        ScanDecision.Key.IDENTIFYING,
        answer = (detectFrame(id, confidence)).answer,
    )

    @Test
    fun `a failed call is not logged and the log keeps the last twelve`() {
        val log = FrameLog(startedAt = 10.0)
        repeat(13) { log.add(judged(), now = 10.0 + (it + 1) * 0.5, rotation = 0) }
        log.add(ScanDecision(ScanDecision.Key.ERROR), now = 20.0, rotation = 0)
        assertEquals(TierCaptureClassification.FRAME_LOG_CAPACITY, log.frames.size)
        assertEquals(12, log.frames.size)
        // The first add (t = 500) fell off; the 2nd add (t = 1000) is now first.
        assertEquals(1000, log.frames.first().t)
        assertEquals(6500, log.frames.last().t)
        assertEquals("identifying", log.frames.first().decision)
    }

    @Test
    fun `a probe is logged with its rotation and the probe decision`() {
        val log = FrameLog(startedAt = 1.0)
        log.addProbe(detectFrame("ca_on_dl", 0.6, second = "ca_ab_id" to 0.1), now = 1.25, rotation = 180)
        log.addProbe(failure(), now = 2.0, rotation = 180)
        val frame = log.frames.single()
        assertEquals(180, frame.rot)
        assertEquals("wrong_way_probe", frame.decision)
        assertEquals(250, frame.t)
        assertEquals("ca_on_dl", frame.top1)
        assertEquals(FrameDiagnostic.round3(0.6 - 0.1), frame.margin)
        assertNull(frame.area)
    }

    @Test
    fun `a vote confirmation is sent with its vote trust`() {
        val confirmed = ClassifierScanPolicy.Confirmed(
            id = "ca_on_dl",
            confidence = 0.6,
            kind = DocumentClassKind.DRIVERS_LICENCE,
            group = DocumentGroup.DRIVERS_LICENCE,
            source = TypeSource.VOTE,
            strength = TypeStrength.MARGIN,
            top3 = listOf(DetectAnswer.Candidate("ca_on_dl", 0.6)),
            votes = 4,
            modelVersion = "m1",
            captureRotation = 0,
        )
        val sent = TierCaptureClassification.from(confirmed, CaptureTrigger.AUTO)
        assertEquals(CaptureTrust.MARGIN_VOTE, sent.trust)
        assertEquals("ca_on_dl", sent.documentType)
        assertEquals(4, sent.votes)
    }
}
