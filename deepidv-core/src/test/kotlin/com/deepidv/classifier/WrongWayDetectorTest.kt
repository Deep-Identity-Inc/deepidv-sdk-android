package com.deepidv.classifier

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrongWayDetectorTest {
    /** A 200 with a card box (or not) and a best guess [top] at [confidence]. */
    private fun frame(
        confidence: Double,
        box: Boolean = true,
        id: String? = null,
        top: String = "ca_on_dl",
    ): DetectOutcome = answer(id = id, confidence = confidence, top3 = listOf(top to confidence), present = box)

    private val failed: DetectOutcome = failure(status = 0)

    /** Normal frames every 0.5 s from t = 0, all at [confidence]. */
    private fun stuck(n: Int, confidence: Double = 0.08): WrongWayDetector {
        val detector = WrongWayDetector()
        for (i in 0 until n) detector.recordFrame(frame(confidence), now = i * 0.5)
        return detector
    }

    private fun probed(detector: WrongWayDetector, outcome: DetectOutcome, at: Double = 4.0): WrongWayDetector {
        val copy = detector.copy()
        copy.recordProbe(outcome, now = at)
        return copy
    }

    @Test
    fun `probes turn the frame a half turn`() {
        assertEquals(180, WrongWayDetector.PROBE_ROTATION)
    }

    @Test
    fun `no probe before a card has been in frame unconfirmed for a second`() {
        assertEquals(1.0, WrongWayDetector.STUCK_DELAY)
        val s = stuck(2)
        assertEquals(0.0, s.stuckSince)
        assertFalse(s.probeDue(0.999))
        assertTrue(s.probeDue(1.0))
    }

    @Test
    fun `after that at most one probe a second`() {
        assertEquals(1.0, WrongWayDetector.PROBE_INTERVAL)
        val s = probed(stuck(8), frame(0.1), at = 3.0)
        assertFalse(s.probeDue(3.5))
        assertFalse(s.probeDue(3.999))
        assertTrue(s.probeDue(4.0))
        // A failed probe counts for the schedule too.
        assertFalse(probed(stuck(8), failed, at = 3.0).probeDue(3.5))
    }

    @Test
    fun `probes go once a second whatever the answer rate`() {
        for (every in listOf(0.5, 1.0)) {
            val s = WrongWayDetector()
            val at = mutableListOf<Double>()
            var t = 0.0
            while (t <= 5 + 1e-9) {
                s.recordFrame(frame(0.08), now = t)
                if (s.probeDue(t)) {
                    at.add(t)
                    s.recordProbe(frame(0.1), now = t)
                }
                t += every
            }
            assertEquals(listOf(1.0, 2.0, 3.0, 4.0, 5.0), at, "every=$every")
        }
    }

    @Test
    fun `no card or a confirmed type ends the run`() {
        val gone = stuck(8)
        gone.recordFrame(frame(0.05, box = false), now = 4.0)
        assertNull(gone.stuckSince)
        assertFalse(gone.probeDue(4.0))
        val recognised = stuck(8)
        recognised.recordFrame(frame(ClassifierVotes.NAMED_FLOOR), now = 4.0)
        assertFalse(recognised.probeDue(4.0))
        // A licence under the named floor isn't recognised: the run goes on.
        val low = stuck(8)
        low.recordFrame(frame(0.45, top = "us_tx_dl"), now = 4.0)
        assertTrue(low.probeDue(4.0))
        // A health card keeps its lower floor.
        val health = stuck(8)
        health.recordFrame(frame(ClassifierVotes.HEALTH_FLOOR, top = "ca_on_hc"), now = 4.0)
        assertFalse(health.probeDue(4.0))
        // Never without a card at all.
        val none = WrongWayDetector()
        for (t in listOf(0.0, 0.5, 1.0, 3.5, 5.0)) none.recordFrame(frame(0.0, box = false), now = t)
        assertFalse(none.probeDue(5.0))
    }

    @Test
    fun `a failed call says nothing`() {
        val s = stuck(8)
        val after = s.copy()
        after.recordFrame(failed, now = 4.0)
        assertEquals(s.recent, after.recent)
        assertEquals(s.stuckSince, after.stuckSince)
        assertEquals(s.lastProbeAt, after.lastProbeAt)
        assertEquals(s.pending, after.pending)
        assertEquals(s.shown, after.shown)
        assertEquals(s.flip, after.flip)
        val probe = probed(s, failed)
        assertEquals(4.0, probe.lastProbeAt)
        assertTrue(probe.pending == null && !probe.shown && !probe.flip)
        assertEquals(s.recent, probe.recent)
    }

    @Test
    fun `the recent mean covers only the last three seconds`() {
        val s = stuck(4, 0.02) // t = 0 ... 1.5 at 0.02
        for (t in listOf(2.0, 2.5, 3.0, 3.5, 4.0, 4.5)) s.recordFrame(frame(0.14), now = t)
        // From t = 1.5 on: one at 0.02 and six at 0.14.
        assertTrue(abs(s.recentMean - (0.02 + 6 * 0.14) / 7) < 1e-9)
    }

    @Test
    fun `a probe shows the note only when it clearly beats the normal frames`() {
        assertEquals(0.5, WrongWayDetector.PROBE_MIN_CONFIDENCE)
        val s = stuck(8, 0.08)
        assertTrue(probed(s, frame(0.6)).shown)
        assertTrue(probed(s, frame(0.5)).shown)
        assertFalse(probed(s, frame(0.45)).shown)
        val high = s.copy()
        high.recent = listOf(WrongWayDetector.Sample(time = 3.0, confidence = 0.55))
        assertFalse(probed(high, frame(0.52)).shown)
    }

    @Test
    fun `the note hides when a probe no longer beats them or a frame is recognised`() {
        val shown = probed(stuck(8), frame(0.5))
        assertTrue(shown.shown)
        assertTrue(shown.holdsCapture)
        assertFalse(probed(shown, frame(0.06)).shown)
        val recognised = shown.copy()
        recognised.recordFrame(frame(0.6), now = 4.0)
        assertFalse(recognised.shown)
    }

    @Test
    fun `two strong probes in a row for the same class flip the scan`() {
        assertEquals(0.75, WrongWayDetector.FLIP_MIN_CONFIDENCE)
        assertEquals(2, WrongWayDetector.FLIP_PROBES)
        val first = probed(stuck(8), frame(0.86, id = "ca_on_dl"))
        assertFalse(first.flip)
        assertFalse(first.shown)
        assertEquals(WrongWayDetector.Pending("ca_on_dl", 1), first.pending)
        // While it waits for its second probe, capture waits, and that probe goes at once.
        assertTrue(first.holdsCapture)
        assertTrue(first.probeDue(4.1))
        val second = probed(first, frame(0.89, id = "ca_on_dl"))
        assertTrue(second.flip)
        assertFalse(second.shown)
        assertFalse(second.holdsCapture)
        assertEquals(stuck(8).recent, second.recent)
    }

    @Test
    fun `a flip needs the same class twice`() {
        val first = probed(stuck(8), frame(0.86, id = "ca_on_dl"))
        val other = probed(first, frame(0.8, top = "ca_ab_dl"))
        assertFalse(other.flip)
        assertEquals(WrongWayDetector.Pending("ca_ab_dl", 1), other.pending)
        val weaker = probed(first, frame(0.6))
        assertFalse(weaker.flip)
        assertNull(weaker.pending)
        assertTrue(weaker.shown, "still beats the normal frames")
        val none = probed(first, frame(0.1))
        assertNull(none.pending)
        assertFalse(none.holdsCapture)
    }

    @Test
    fun `a recognised normal frame drops a pending flip`() {
        val first = probed(stuck(8), frame(0.86, id = "ca_on_dl"))
        first.recordFrame(frame(0.8), now = 4.5)
        assertNull(first.pending)
    }

    @Test
    fun `only a known document flips the scan`() {
        for (id in listOf("no_id", "xx_unknown_dl")) {
            val s = probed(probed(stuck(8), frame(0.9, top = id)), frame(0.9, top = id))
            assertFalse(s.flip, "id=$id")
            assertNull(s.pending, "id=$id")
        }
    }

    @Test
    fun `a strong probe that does not beat the normal frames never flips`() {
        val s = stuck(8)
        s.recent = listOf(WrongWayDetector.Sample(time = 3.0, confidence = 0.9))
        assertFalse(probed(probed(s, frame(0.8)), frame(0.8)).flip)
    }

    @Test
    fun `a card the right way up that scores as well turned over is left alone`() {
        // A card out of position: its frames name it at about 0.88 but never confirm,
        // and turned over it scores about the same.
        assertEquals(0.15, WrongWayDetector.SAME_CLASS_MARGIN)
        val s = WrongWayDetector()
        for ((n, score) in listOf(0.87, 0.88, 0.88, 0.87).withIndex()) {
            s.recordFrame(frame(score, top = "gb_dvla_dl"), confirmed = false, now = n * 0.5)
        }
        val probe = frame(0.89, id = "gb_dvla_dl", top = "gb_dvla_dl")
        val twice = probed(probed(s, probe, at = 2.0), probe, at = 3.0)
        assertFalse(twice.flip)
        assertNull(twice.pending)
        assertFalse(twice.shown, "no turn-the-card note either")
        assertFalse(twice.holdsCapture)
    }

    @Test
    fun `a probe naming the same class flips when it clearly beats the frames`() {
        val s = WrongWayDetector()
        for ((n, score) in listOf(0.65, 0.7, 0.68, 0.69).withIndex()) {
            s.recordFrame(frame(score, top = "ca_on_dl"), confirmed = false, now = n * 0.5)
        }
        val probe = frame(0.9, id = "ca_on_dl")
        assertTrue(probed(probed(s, probe, at = 2.0), probe, at = 3.0).flip)
        // Under the margin over the frames' mean (0.68): no flip.
        val close = frame(0.8, id = "ca_on_dl")
        assertFalse(probed(probed(s, close, at = 2.0), close, at = 3.0).flip)
    }

    @Test
    fun `an upside down card read as another class still flips`() {
        // An upside-down Ontario licence read as a UK one at a good score.
        val s = WrongWayDetector()
        for ((n, score) in listOf(0.82, 0.61, 0.7, 0.66).withIndex()) {
            s.recordFrame(frame(score, top = "gb_dvla_dl"), confirmed = false, now = n * 0.5)
        }
        val probe = frame(0.9, id = "ca_on_dl")
        assertTrue(probed(probed(s, probe, at = 2.0), probe, at = 3.0).flip)
    }

    @Test
    fun `an upside down licence flips before the untyped capture`() {
        // Made-up scores in the range an upside-down card gets for a wrong class,
        // with probes scoring as a known card the right way up.
        val scores = listOf(0.385, 0.205, 0.336, 0.418, 0.508, 0.336, 0.418, 0.385, 0.336, 0.418)
        val memo = ScanMemo()
        val s = WrongWayDetector()
        var flippedAt: Double? = null
        for ((n, score) in scores.withIndex()) {
            if (flippedAt != null) break
            val t = n * 0.5
            val got = frame(score, id = if (score >= 0.502) "us_tx_dl" else null, top = "us_tx_dl")
            val d = ClassifierVotes.decide(got, frameGood = true, memo = memo) { it.endsWith("_dl") }
            assertNotEquals(ScanDecision.Key.CLASSIFIED, d.key, "frame $n confirmed the wrong class")
            s.recordFrame(got, confirmed = false, now = t)
            if (s.probeDue(t)) {
                s.recordProbe(frame(0.87, id = "ca_on_dl"), now = t)
                if (s.flip) flippedAt = t
            }
        }
        assertNotNull(flippedAt)
        assertTrue(flippedAt < ClassifierScanPolicy.UNTYPED_CAPTURE_DELAY)
    }

    @Test
    fun `answers about a second apart still flip well before the untyped hold`() {
        val answers = listOf(
            4.017 to 0.25, 4.832 to 0.222, 5.831 to 0.232, 7.266 to 0.214, 8.29 to 0.151, 10.136 to 0.327,
        )
        val s = WrongWayDetector()
        var flippedAt: Double? = null
        for ((t, score) in answers) {
            s.recordFrame(frame(score, top = "us_ga_dl"), confirmed = false, now = t)
            if (flippedAt == null && s.probeDue(t)) {
                s.recordProbe(frame(0.9, id = "ca_on_dl"), now = t)
                if (s.flip) flippedAt = t
            }
        }
        assertEquals(7.266, flippedAt)
        assertTrue(flippedAt!! < 4.017 + ClassifierScanPolicy.UNTYPED_CAPTURE_DELAY)
    }

    @Test
    fun `a NaN confidence frame in the recent window never lets a probe flip`() {
        val s = stuck(6)
        s.recordFrame(frame(Double.NaN), now = 3.0)
        assertTrue(s.recentMean.isNaN())
        val probe = frame(0.9, id = "ca_ab_dl", top = "ca_ab_dl")
        assertFalse(s.probeBeats(probe))
        assertFalse(probed(probed(s, probe, at = 4.0), probe, at = 5.0).flip)
    }

    @Test
    fun `a copy is independent of the original`() {
        val original = stuck(8)
        val copy = original.copy()
        copy.recordProbe(frame(0.6), now = 4.0)
        assertTrue(copy.shown)
        assertFalse(original.shown)
        assertNull(original.lastProbeAt)
    }
}
