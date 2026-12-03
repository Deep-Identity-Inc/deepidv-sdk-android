package com.deepidv.classifier

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClassifierVotesTest {
    private fun run(
        frames: List<DetectOutcome>,
        good: List<Boolean>? = null,
        allow: (String) -> Boolean = { true },
    ): List<ScanDecision> {
        val memo = ScanMemo()
        return frames.mapIndexed { i, frame ->
            ClassifierVotes.decide(frame, good?.get(i) ?: true, memo, allow)
        }
    }

    @Test
    fun `three of five health card frames under the named floor confirm by vote`() {
        val out = run(
            listOf(
                detectFrame("ca_on_hc", 0.44), detectFrame("ca_on_hc", 0.46),
                detectFrame("ca_on_hc", 0.15), detectFrame("ca_on_hc", 0.45),
            ),
        )
        assertEquals(
            listOf(
                ScanDecision.Key.IDENTIFYING, ScanDecision.Key.IDENTIFYING,
                ScanDecision.Key.IDENTIFYING, ScanDecision.Key.CLASSIFIED,
            ),
            out.map { it.key },
        )
        assertEquals(ScanDoc(id = "ca_on_hc", confidence = 0.45, votes = 3), out[3].doc)
        assertEquals(TypeSource.VOTE, out[3].source)
    }

    @Test
    fun `a frame under the health floor does not vote`() {
        val low = ClassifierVotes.HEALTH_FLOOR - 0.01
        val out = run(
            listOf(
                detectFrame("ca_on_hc", 0.4), detectFrame("ca_on_hc", low),
                detectFrame("ca_on_hc", low), detectFrame("ca_on_hc", 0.4),
            ),
        )
        assertTrue(out.all { it.key == ScanDecision.Key.IDENTIFYING })
    }

    @Test
    fun `a type the vote may not confirm never confirms by votes`() {
        val out = run(
            listOf(detectFrame("us_ga_dl", 0.4), detectFrame("us_ga_dl", 0.42), detectFrame("us_ga_dl", 0.41)),
            allow = { it != "us_ga_dl" },
        )
        assertTrue(out.all { it.key == ScanDecision.Key.IDENTIFYING })
    }

    @Test
    fun `the classifier naming a type on two frames in a row confirms it as API`() {
        val out = run(listOf(detectFrame("ca_on_dl", 0.7), detectFrame("ca_on_dl", 0.7)), allow = { false })
        assertEquals(listOf(ScanDecision.Key.IDENTIFYING, ScanDecision.Key.CLASSIFIED), out.map { it.key })
        assertEquals(TypeSource.API, out[1].source)
        assertEquals(TypeStrength.STRONG, out[1].strength)
        assertNull(out[1].doc?.votes)
    }

    @Test
    fun `frames the streak misses still confirm as votes`() {
        val out = run(
            listOf(
                detectFrame("ca_on_dl", 0.56), detectFrame("us_ga_dl", 0.6),
                detectFrame("ca_on_dl", 0.58),
                detectFrame("us_ga_dl", 0.6), detectFrame("ca_on_dl", 0.57),
            ),
            allow = { it == "ca_on_dl" },
        )
        assertEquals(
            listOf(
                ScanDecision.Key.IDENTIFYING, ScanDecision.Key.IDENTIFYING, ScanDecision.Key.IDENTIFYING,
                ScanDecision.Key.IDENTIFYING, ScanDecision.Key.CLASSIFIED,
            ),
            out.map { it.key },
        )
        assertEquals(TypeSource.VOTE, out[4].source)
    }

    @Test
    fun `the card leaving the frame clears the votes`() {
        val memo = ScanMemo()
        ClassifierVotes.decide(detectFrame("ca_on_hc", 0.44), true, memo) { true }
        ClassifierVotes.decide(detectFrame("ca_on_hc", 0.45), true, memo) { true }
        val gone = ClassifierVotes.decide(detectFrame("ca_on_hc", 0.2, present = false), true, memo) { true }
        assertEquals(ScanDecision.Key.NO_ID, gone.key)
        assertTrue(memo.votes.isEmpty())
        val back = ClassifierVotes.decide(detectFrame("ca_on_hc", 0.46), true, memo) { true }
        assertEquals(ScanDecision.Key.IDENTIFYING, back.key)
    }

    @Test
    fun `only the last five good frames count`() {
        val out = run(
            listOf(
                detectFrame("ca_on_hc", 0.44), detectFrame("ca_on_hc", 0.45),
                detectFrame("us_ga_dl", 0.4),
                detectFrame("us_ga_dl", 0.4), detectFrame("us_ga_dl", 0.4),
                detectFrame("ca_on_hc", 0.46),
                detectFrame("ca_on_hc", 0.46),
            ),
            allow = { it == "ca_on_hc" },
        )
        assertEquals(ScanDecision.Key.IDENTIFYING, out[5].key)
        assertEquals(ScanDecision.Key.IDENTIFYING, out[6].key)
    }

    @Test
    fun `tally ignores unknown frames and returns null below the bar`() {
        val three = listOf(VoteEntry("a", 0.5), VoteEntry("a", 0.5), VoteEntry("a", 0.5))
        assertNull(ClassifierVotes.tally(listOf(VoteEntry(null, 0.0), VoteEntry("a", 0.5), VoteEntry("a", 0.5))) { true })
        assertNull(ClassifierVotes.tally(three) { false })
        assertEquals("a", ClassifierVotes.tally(three) { true }?.id)
    }

    @Test
    fun `a frame that failed the on device check neither extends a streak nor votes`() {
        val out = run(
            List(6) { detectFrame("ca_on_dl", 0.7) },
            good = listOf(true, false, true, false, true, false),
        )
        assertEquals(
            listOf(
                ScanDecision.Key.IDENTIFYING, ScanDecision.Key.QUALITY, ScanDecision.Key.IDENTIFYING,
                ScanDecision.Key.QUALITY, ScanDecision.Key.CLASSIFIED, ScanDecision.Key.QUALITY,
            ),
            out.map { it.key },
        )
        assertEquals(TypeSource.VOTE, out[4].source)
    }

    @Test
    fun `failed calls count in a row and an answer resets them`() {
        val memo = ScanMemo()
        ClassifierVotes.decide(failure(503), true, memo) { true }
        val second = ClassifierVotes.decide(failure(0), true, memo) { true }
        assertEquals(ScanDecision.Key.ERROR, second.key)
        assertEquals(2, memo.errors)
        ClassifierVotes.decide(detectFrame("ca_on_dl", 0.7), true, memo) { true }
        assertEquals(0, memo.errors)
    }

    @Test
    fun `the named floor is half and the health floor stays lower`() {
        assertEquals(0.5, ClassifierVotes.NAMED_FLOOR)
        assertEquals(0.2, ClassifierVotes.HEALTH_FLOOR)
        assertEquals(0.5, ClassifierVotes.floor("ca_on_dl"))
        assertEquals(0.2, ClassifierVotes.floor("ca_on_hc"))
        // Low licence scores don't confirm a licence...
        val low = run(
            listOf(
                detectFrame("ca_on_dl", 0.21), detectFrame("ca_on_dl", 0.24),
                detectFrame("us_ga_dl", 0.3), detectFrame("ca_on_dl", 0.2),
            ),
        )
        assertTrue(low.all { it.key == ScanDecision.Key.IDENTIFYING })
        // ...three at the floor do, as a vote...
        val out = run(
            listOf(
                detectFrame("ca_on_dl", 0.5), detectFrame("ca_on_dl", 0.501),
                detectFrame("us_ga_dl", 0.3), detectFrame("ca_on_dl", 0.5),
            ),
        )
        assertEquals(TypeSource.VOTE, out[3].source)
        assertEquals(ScanDoc(id = "ca_on_dl", confidence = 0.5, votes = 3), out[3].doc)
        // ...and a health card still confirms at its own floor.
        val hc = run(
            listOf(detectFrame("ca_on_hc", 0.21), detectFrame("ca_on_hc", 0.24), detectFrame("ca_on_hc", 0.2)),
        )
        assertEquals(ScanDoc(id = "ca_on_hc", confidence = 0.2, votes = 3), hc[2].doc)
    }

    @Test
    fun `an upside down card scoring low for a wrong class never confirms it`() {
        val out = run(listOf(0.385, 0.205, 0.336, 0.418, 0.508).map { detectFrame("us_tx_dl", it) })
        assertTrue(out.all { it.key == ScanDecision.Key.IDENTIFYING })
    }

    @Test
    fun `the strong vote needs four of five with mean confidence and margin`() {
        assertEquals(4, ClassifierVotes.STRONG_VOTES)
        assertEquals(0.25, ClassifierVotes.STRONG_MEAN_CONFIDENCE)
        assertEquals(0.15, ClassifierVotes.STRONG_MEAN_MARGIN)
        fun w(c: Double, m: Double) = VoteEntry("ca_on_dl", c, margin = m)
        val other = VoteEntry("us_ga_dl", 0.2, margin = 0.05)
        assertEquals(
            TypeStrength.STRONG,
            ClassifierVotes.strength(listOf(w(0.3, 0.2), w(0.25, 0.2), w(0.22, 0.15), w(0.28, 0.18), other), "ca_on_dl"),
        )
        // Only 3 of 5 agree.
        assertEquals(
            TypeStrength.WEAK,
            ClassifierVotes.strength(listOf(w(0.6, 0.5), w(0.6, 0.5), w(0.6, 0.5), other, other), "ca_on_dl"),
        )
        // Mean confidence under 0.25 but a clear margin at 0.20+: a margin vote.
        assertEquals(
            TypeStrength.MARGIN,
            ClassifierVotes.strength(listOf(w(0.22, 0.2), w(0.23, 0.2), w(0.24, 0.2), w(0.24, 0.2)), "ca_on_dl"),
        )
        assertEquals(
            TypeStrength.WEAK,
            ClassifierVotes.strength(listOf(w(0.18, 0.2), w(0.19, 0.2), w(0.19, 0.2), w(0.19, 0.2)), "ca_on_dl"),
        )
        // A close second guess.
        assertEquals(
            TypeStrength.WEAK,
            ClassifierVotes.strength(listOf(w(0.3, 0.1), w(0.3, 0.12), w(0.3, 0.14), w(0.3, 0.14)), "ca_on_dl"),
        )
    }

    @Test
    fun `a margin vote is never a health card or an unknown class`() {
        fun w(id: String) = VoteEntry(id, 0.22, margin = 0.2)
        assertEquals(TypeStrength.WEAK, ClassifierVotes.strength(List(4) { w("ca_on_hc") }, "ca_on_hc"))
        assertEquals(TypeStrength.WEAK, ClassifierVotes.strength(List(4) { w("xx_new_dl") }, "xx_new_dl"))
    }

    @Test
    fun `a vote turns strong once the window supports it`() {
        // The second guess is 0.04, so each frame's margin is its confidence minus 0.04.
        val out = run(
            listOf(
                detectFrame("ca_on_dl", 0.5), detectFrame("ca_on_dl", 0.501),
                detectFrame("ca_on_dl", 0.5), detectFrame("ca_on_dl", 0.501),
            ),
        )
        assertEquals(ScanDecision.Key.CLASSIFIED, out[2].key)
        assertEquals(TypeStrength.WEAK, out[2].strength)
        assertEquals(TypeStrength.STRONG, out[3].strength)
    }

    @Test
    fun `an answer with no type keeps the best guess`() {
        val out = run(listOf(detectFrame("ca_on_dl", 0.3)))
        assertEquals(ScanDecision.Key.IDENTIFYING, out[0].key)
        assertEquals(DetectAnswer.Candidate("ca_on_dl", 0.3), out[0].top)
        assertNull(out[0].doc)
    }

    @Test
    fun `a NaN confidence never votes`() {
        val nan = List(3) { VoteEntry("a", Double.NaN) }
        assertNull(ClassifierVotes.tally(nan) { true })
    }
}
