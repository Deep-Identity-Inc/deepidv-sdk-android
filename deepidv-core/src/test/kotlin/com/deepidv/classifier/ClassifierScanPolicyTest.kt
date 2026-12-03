package com.deepidv.classifier

import com.deepidv.DocumentType
import com.deepidv.classifier.ClassifierScanPolicy as Policy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val ok = DetectOutcome.Answer(DetectAnswer(present = true))
private const val HOLD = Policy.HOLD_DURATION
private const val UNTYPED = Policy.UNTYPED_CAPTURE_DELAY

private fun context(
    picked: DocumentGroup? = DocumentGroup.DRIVERS_LICENCE,
    health: HealthPolicy = HealthPolicy.STRICT,
    now: Double = 0.0,
    votes: List<VoteEntry> = emptyList(),
    wrongWay: Boolean = false,
) = Policy.Context(picked, health, now, votes, wrongWay)

/** A decision confirming [id]: by the classifier, or by vote when [voted]. */
private fun classified(id: String, voted: Boolean = false, strength: TypeStrength? = null) = ScanDecision(
    ScanDecision.Key.CLASSIFIED,
    source = if (voted) TypeSource.VOTE else TypeSource.API,
    strength = strength ?: if (voted) TypeStrength.WEAK else TypeStrength.STRONG,
    answer = DetectAnswer(
        present = true,
        documentType = DetectAnswer.DocumentTypeGuess(
            id = id,
            confidence = 0.8,
            top3 = listOf(DetectAnswer.Candidate(id, 0.8)),
        ),
        modelVersion = "m1",
    ),
    doc = ScanDoc(id = id, confidence = 0.8, votes = if (voted) 3 else null),
)

private val steady = ScanDecision(ScanDecision.Key.IDENTIFYING)
private val noID = ScanDecision(ScanDecision.Key.NO_ID)
private val quality = ScanDecision(ScanDecision.Key.QUALITY)
private val error = ScanDecision(ScanDecision.Key.ERROR)

/** The vote window while the licence still leads. */
private val licenceVotes = List(3) { VoteEntry("ca_on_dl", 0.6, margin = 0.5) }

private fun step(
    state: Policy.State,
    decision: ScanDecision,
    context: Policy.Context,
    outcome: DetectOutcome = ok,
): Policy.Step = Policy.step(state, decision, outcome, context)

class ClassifierScanPolicyTest {
    // Fail-over

    @Test
    fun `the classifier gives up after three failed calls in a row`() {
        assertEquals(3, Policy.FALLBACK_AFTER)
        var state = Policy.State()
        val reasons = mutableListOf<String?>()
        for (status in listOf(500, 0, 503)) {
            val s = step(state, error, context(), outcome = DetectOutcome.Failure(status))
            state = s.state
            reasons.add(s.fallback)
        }
        assertNull(reasons[0])
        assertNull(reasons[1])
        assertEquals("classifier failed 3 times in a row (last: HTTP 503)", reasons[2])
    }

    @Test
    fun `a network error is named as one`() {
        var state = Policy.State()
        var last: String? = null
        repeat(3) {
            val s = step(state, error, context(), outcome = DetectOutcome.Failure(0))
            state = s.state
            last = s.fallback
        }
        assertEquals("classifier failed 3 times in a row (last: network error)", last)
    }

    @Test
    fun `an answer in between resets the count`() {
        var state = Policy.State()
        state = step(state, error, context(), outcome = DetectOutcome.Failure(0)).state
        state = step(state, error, context(), outcome = DetectOutcome.Failure(0)).state
        state = step(state, noID, context()).state
        assertEquals(0, state.failures)
        assertNull(step(state, error, context(), outcome = DetectOutcome.Failure(0)).fallback)
    }

    // Capture and the hold

    @Test
    fun `a confirmed type of the picked document is captured after the hold`() {
        for ((decision, reason) in listOf(
            classified("ca_on_dl") to Policy.CaptureReason.TYPED,
            classified("ca_on_dl", voted = true) to Policy.CaptureReason.VOTED,
        )) {
            val first = step(Policy.State(), decision, context())
            assertNull(first.capture)
            assertEquals(reason, step(first.state, decision, context(now = HOLD)).capture)
        }
    }

    @Test
    fun `a vote starts the hold instead of capturing on that frame`() {
        val s = step(Policy.State(), classified("ca_on_dl", voted = true), context(now = 0.3))
        assertEquals(Policy.Shown.CLASSIFIED, s.shown)
        assertNull(s.capture)
        assertEquals(Policy.Hold(key = "ca_on_dl", reason = Policy.CaptureReason.VOTED, since = 0.3), s.state.hold)
    }

    @Test
    fun `the hold completes on a still good card and not before`() {
        val start = step(Policy.State(), classified("ca_on_dl"), context(now = 1.0))
        assertNull(Policy.holdDue(start.state, 1 + HOLD - 0.001))
        assertEquals(Policy.CaptureReason.TYPED, Policy.holdDue(start.state, 1 + HOLD))
        // A good answer during the hold keeps it unchanged.
        val mid = step(start.state, steady, context(now = 1.6, votes = licenceVotes))
        assertNull(mid.capture)
        assertEquals(start.state.hold, mid.state.hold)
        // An answer after the hold has run out takes the photo itself.
        assertEquals(
            Policy.CaptureReason.TYPED,
            step(mid.state, steady, context(now = 2.3, votes = licenceVotes)).capture,
        )
    }

    @Test
    fun `a bad answer during the hold cancels it`() {
        for (decision in listOf(noID, quality)) {
            val start = step(Policy.State(), classified("ca_on_dl"), context())
            val cancelled = step(start.state, decision, context(now = 0.6, votes = licenceVotes))
            assertNull(cancelled.state.hold, "$decision")
            assertNull(cancelled.capture, "$decision")
            assertNull(Policy.holdDue(cancelled.state, HOLD), "$decision")
        }
    }

    @Test
    fun `a failed call during the hold cancels it`() {
        val start = step(Policy.State(), classified("ca_on_dl"), context())
        val failed = step(start.state, error, context(now = 0.6), outcome = DetectOutcome.Failure(503))
        assertNull(failed.state.hold)
    }

    @Test
    fun `another leading type during the hold starts its own`() {
        val start = step(Policy.State(), classified("ca_on_dl", voted = true), context())
        val other = step(start.state, classified("ca_ab_dl", voted = true), context(now = 0.6))
        assertNull(other.capture)
        assertEquals(Policy.Hold(key = "ca_ab_dl", reason = Policy.CaptureReason.VOTED, since = 0.6), other.state.hold)
        assertNull(Policy.holdDue(other.state, HOLD))
        // The leading type dropping out of the vote window cancels it too.
        val dropped = step(
            start.state,
            steady,
            context(now = 0.6, votes = listOf(VoteEntry("us_ga_dl", 0.3, margin = 0.2))),
        )
        assertNull(dropped.state.hold)
    }

    @Test
    fun `a health card during the hold cancels it`() {
        val start = step(Policy.State(), classified("ca_on_dl"), context())
        val health = step(start.state, classified("ca_on_hc"), context(now = 0.6))
        assertEquals(Policy.Shown.HEALTH_CARD, health.shown)
        assertNull(health.state.hold)
        assertNull(step(health.state, classified("ca_on_hc"), context(now = 1.8)).capture)
    }

    @Test
    fun `an untyped hold carries on when the card is typed during it`() {
        val first = step(Policy.State(), steady, context())
        val held = step(first.state, steady, context(now = UNTYPED))
        val typed = step(held.state, classified("ca_on_dl"), context(now = UNTYPED + 0.5))
        assertEquals(Policy.Hold(key = "ca_on_dl", reason = Policy.CaptureReason.TYPED, since = UNTYPED), typed.state.hold)
    }

    @Test
    fun `an untyped good card starts its hold after five seconds`() {
        assertEquals(5.0, UNTYPED)
        val first = step(Policy.State(), steady, context(now = 1.0))
        assertNull(first.capture)
        val early = step(first.state, steady, context(now = 1 + UNTYPED - 0.001))
        assertNull(early.state.hold)
        val held = step(early.state, steady, context(now = 1 + UNTYPED))
        assertNull(held.capture)
        assertEquals(Policy.Hold(key = null, reason = Policy.CaptureReason.UNTYPED, since = 1 + UNTYPED), held.state.hold)
        assertEquals(Policy.CaptureReason.UNTYPED, Policy.holdDue(held.state, 1 + UNTYPED + HOLD))
    }

    @Test
    fun `a passport page is captured once good for a second and a half with no hold`() {
        assertEquals(1.5, Policy.PASSPORT_CAPTURE_DELAY)
        val page = context(picked = DocumentGroup.PASSPORT, health = HealthPolicy.API_ONLY, now = 1.0)
        val first = step(Policy.State(), steady, page)
        assertNull(first.capture)
        val early = step(first.state, steady, page.copy(now = 2.499))
        assertNull(early.capture)
        val due = step(early.state, steady, page.copy(now = 2.5))
        assertEquals(Policy.CaptureReason.PASSPORT, due.capture, "no hold on top")
        assertEquals(Policy.Shown.IDENTIFYING, due.shown)
    }

    @Test
    fun `a passport page that leaves starts its steady time again`() {
        val page = context(picked = DocumentGroup.PASSPORT, health = HealthPolicy.API_ONLY, now = 0.0)
        val first = step(Policy.State(), steady, page)
        val gone = step(first.state, noID, page.copy(now = 1.0))
        val back = step(gone.state, steady, page.copy(now = 1.5))
        assertNull(step(back.state, steady, page.copy(now = 2.9)).capture)
        assertEquals(Policy.CaptureReason.PASSPORT, step(back.state, steady, page.copy(now = 3.0)).capture)
    }

    @Test
    fun `a licence held up for a passport is named and never auto captured`() {
        var state = Policy.State()
        val steps = mutableListOf<Policy.Step>()
        for (i in 0..10) {
            val s = step(
                state,
                classified("ca_on_dl"),
                context(picked = DocumentGroup.PASSPORT, health = HealthPolicy.API_ONLY, now = i * 0.5),
            )
            steps.add(s)
            state = s.state
        }
        assertTrue(steps.all { it.shown == Policy.Shown.MISMATCH && it.mismatch?.id == "ca_on_dl" })
        assertTrue(steps.all { it.capture == null && it.state.hold == null })
    }

    @Test
    fun `the card warning in the passport step stays until the card leaves`() {
        fun page(now: Double) = context(picked = DocumentGroup.PASSPORT, health = HealthPolicy.API_ONLY, now = now)
        val named = step(Policy.State(), classified("gb_dvla_dl"), page(0.0))
        // The classifier stops naming it, or the frame is soft: still the warning,
        // and no capture however long it stays.
        var state = named.state
        for ((i, decision) in listOf(steady, quality, error, steady, steady, steady).withIndex()) {
            val s = step(state, decision, page((i + 1).toDouble()))
            assertEquals("gb_dvla_dl", s.mismatch?.id)
            assertNull(s.capture)
            state = s.state
        }
        // Once it leaves the frame, a page held up afterwards captures as usual.
        val gone = step(state, noID, page(8.0))
        assertNull(gone.state.cardInPassport)
        val back = step(gone.state, steady, page(9.0))
        assertEquals(Policy.Shown.IDENTIFYING, back.shown)
        assertEquals(Policy.CaptureReason.PASSPORT, step(back.state, steady, page(10.5)).capture)
    }

    @Test
    fun `a weak card guess on a passport page never blocks it`() {
        // Passport pages sometimes get one card guess the classifier doesn't stand
        // by: only a type it confirms counts.
        fun page(now: Double) = context(picked = DocumentGroup.PASSPORT, health = HealthPolicy.API_ONLY, now = now)
        val guess = ScanDecision(
            ScanDecision.Key.IDENTIFYING,
            source = TypeSource.API,
            doc = ScanDoc(id = "gb_dvla_dl", confidence = 0.62),
        )
        val first = step(Policy.State(), guess, page(0.0))
        assertNull(first.state.cardInPassport)
        assertEquals(Policy.CaptureReason.PASSPORT, step(first.state, steady, page(1.5)).capture)
    }

    @Test
    fun `the upside down check holds every capture`() {
        val start = step(Policy.State(), classified("ca_on_dl"), context(wrongWay = true))
        assertNull(start.state.hold)
        val later = step(start.state, classified("ca_on_dl"), context(now = 3.0, wrongWay = true))
        assertNull(later.capture)
        assertNull(later.state.hold)
        // Once it clears, the hold starts afresh.
        val cleared = step(later.state, classified("ca_on_dl"), context(now = 4.0))
        assertEquals(4.0, cleared.state.hold?.since)
    }

    // Another document

    @Test
    fun `another kind of document is named and its type is never taken`() {
        val s = step(Policy.State(), classified("ca_on_dl"), context(picked = DocumentGroup.PASSPORT))
        assertEquals(Policy.Shown.MISMATCH, s.shown)
        assertEquals(Policy.Mismatch(id = "ca_on_dl", group = DocumentGroup.DRIVERS_LICENCE), s.mismatch)
        assertNull(s.capture)
        assertNull(s.state.doc)
        assertNull(s.state.hold)
    }

    @Test
    fun `the mismatch is advisory and the untyped capture still runs`() {
        for ((picked, id) in listOf(
            DocumentGroup.DRIVERS_LICENCE to "us_passport_book",
            DocumentGroup.PERMANENT_RESIDENT to "ca_on_dl",
        )) {
            var state = Policy.State()
            val steps = mutableListOf<Policy.Step>()
            for (i in 0..14) {
                val s = step(state, classified(id), context(picked = picked, now = i * 0.6))
                steps.add(s)
                state = s.state
            }
            assertTrue(steps.all { it.shown == Policy.Shown.MISMATCH && it.mismatch?.id == id })
            assertEquals(Policy.CaptureReason.UNTYPED, steps.first { it.state.hold != null }.state.hold?.reason)
            assertTrue(steps.any { it.capture == Policy.CaptureReason.UNTYPED })
        }
    }

    @Test
    fun `the ID card licence confusion shows no mismatch either way`() {
        for ((picked, id) in listOf(
            DocumentGroup.DRIVERS_LICENCE to "ca_ab_id",
            DocumentGroup.DRIVERS_LICENCE to "ca_mb_id",
            DocumentGroup.NATIONAL to "ca_on_dl",
            DocumentGroup.NATIONAL to "us_ga_dl",
        )) {
            var state = Policy.State()
            val steps = mutableListOf<Policy.Step>()
            for (i in 0..14) {
                val s = step(state, classified(id), context(picked = picked, now = i * 0.6))
                steps.add(s)
                state = s.state
            }
            assertTrue(steps.all { it.mismatch == null && it.shown == Policy.Shown.IDENTIFYING }, "$picked / $id")
            assertTrue(steps.any { it.capture == Policy.CaptureReason.UNTYPED }, "$picked / $id")
        }
        // Any other pair still gets the note.
        assertEquals(
            Policy.Shown.MISMATCH,
            step(Policy.State(), classified("ca_ab_id"), context(picked = DocumentGroup.PASSPORT)).shown,
        )
    }

    @Test
    fun `a type confirmed only by vote never claims another document`() {
        val s = step(Policy.State(), classified("ca_on_dl", voted = true), context(picked = DocumentGroup.PASSPORT))
        assertNull(s.mismatch)
        assertEquals(Policy.Shown.CLASSIFIED, s.shown)
        assertEquals(
            Policy.Chip(Policy.ShownDoc("ca_on_dl", TypeSource.VOTE, TypeStrength.WEAK), pending = false),
            s.chip,
        )
    }

    // The sticky document

    @Test
    fun `the document stays while three of the last five still put it first`() {
        val first = step(Policy.State(), classified("ca_on_dl", voted = true), context())
        val held = step(
            first.state,
            steady,
            context(
                votes = listOf(
                    VoteEntry("ca_on_dl", 0.6, margin = 0.5), VoteEntry("ca_on_dl", 0.55, margin = 0.5),
                    VoteEntry("us_ga_dl", 0.5, margin = 0.05), VoteEntry("ca_on_dl", 0.52, margin = 0.1),
                ),
            ),
        )
        assertEquals(
            Policy.Chip(Policy.ShownDoc("ca_on_dl", TypeSource.VOTE, TypeStrength.WEAK), pending = false),
            held.chip,
        )
        val dropped = step(
            held.state,
            steady,
            context(
                votes = listOf(
                    VoteEntry("ca_on_dl", 0.55, margin = 0.2), VoteEntry("us_ga_dl", 0.5, margin = 0.05),
                    VoteEntry("us_ga_dl", 0.51, margin = 0.05), VoteEntry("ca_on_dl", 0.52, margin = 0.1),
                ),
            ),
        )
        assertNull(dropped.chip)
        // Frames under the named floor don't keep a licence, however many put it first.
        val low = step(held.state, steady, context(votes = List(3) { VoteEntry("ca_on_dl", 0.45, margin = 0.4) }))
        assertNull(low.chip)
    }

    @Test
    fun `the document goes when the card leaves and survives a failed call`() {
        val first = step(Policy.State(), classified("ca_on_dl", voted = true), context())
        assertEquals(
            "ca_on_dl",
            step(first.state, error, context(), outcome = DetectOutcome.Failure(503)).chip?.doc?.id,
        )
        assertNull(step(first.state, noID, context()).chip)
    }

    @Test
    fun `for the same type trust moves up but never down`() {
        val weak = step(Policy.State(), classified("ca_on_dl", voted = true), context())
        val up = step(weak.state, classified("ca_on_dl", voted = true, strength = TypeStrength.STRONG), context())
        assertEquals(TypeStrength.STRONG, up.chip?.doc?.strength)
        val again = step(up.state, classified("ca_on_dl", voted = true), context())
        assertEquals(TypeStrength.STRONG, again.chip?.doc?.strength)
        val api = step(again.state, classified("ca_on_dl"), context())
        assertEquals(TypeSource.API, api.chip?.doc?.source)
        assertEquals(
            TypeSource.API,
            step(api.state, classified("ca_on_dl", voted = true), context()).chip?.doc?.source,
        )
    }

    @Test
    fun `a first guess shows as a pending chip`() {
        val guess = ScanDecision(
            ScanDecision.Key.IDENTIFYING,
            source = TypeSource.API,
            doc = ScanDoc(id = "ca_on_dl", confidence = 0.6),
        )
        val s = step(Policy.State(), guess, context())
        assertEquals(
            Policy.Chip(Policy.ShownDoc("ca_on_dl", TypeSource.API, TypeStrength.WEAK), pending = true),
            s.chip,
        )
    }

    // What is sent with the photo

    @Test
    fun `the confirmed classification carries kind group source votes top3 and model`() {
        val memo = ScanMemo()
        memo.votes.addAll(
            listOf(
                VoteEntry("ca_on_dl", 0.8), VoteEntry("ca_on_dl", 0.6), VoteEntry("us_ga_dl", 0.4),
                VoteEntry("ca_on_dl", 0.1),
            ),
        )
        val confirmed = Policy.confirmed(classified("ca_on_dl"), memo, shown = null)
        assertEquals(
            Policy.Confirmed(
                id = "ca_on_dl",
                confidence = 0.8,
                kind = DocumentClassKind.DRIVERS_LICENCE,
                group = DocumentGroup.DRIVERS_LICENCE,
                source = TypeSource.API,
                strength = TypeStrength.STRONG,
                top3 = listOf(DetectAnswer.Candidate("ca_on_dl", 0.8)),
                votes = 2,
                modelVersion = "m1",
                captureRotation = 0,
            ),
            confirmed,
        )
        assertEquals(TypeSource.VOTE, Policy.confirmed(classified("ca_on_dl", voted = true), memo, shown = null)?.source)
        assertEquals(
            180,
            Policy.confirmed(classified("ca_on_dl"), memo, shown = null, captureRotation = 180)?.captureRotation,
        )
        assertNull(Policy.confirmed(steady, memo, shown = null))
    }

    @Test
    fun `what is reported carries the shown trust for that type`() {
        val c = Policy.confirmed(
            classified("ca_on_dl", voted = true),
            ScanMemo(),
            shown = Policy.ShownDoc("ca_on_dl", TypeSource.VOTE, TypeStrength.STRONG),
        )
        assertEquals(TypeStrength.STRONG, c?.strength)
        assertEquals(TypeSource.VOTE, c?.source)
    }

    // Running the scan end to end

    @Test
    fun `the running policy decides and steps in one`() {
        val policy = Policy(DocumentType.DRIVERS_LICENSE)
        assertEquals(DocumentGroup.DRIVERS_LICENCE, policy.picked)
        assertEquals(HealthPolicy.STRICT, policy.health)
        val first = policy.step(detectFrame("ca_on_dl", 0.8), frameGood = true, now = 0.0)
        assertEquals(Policy.Shown.IDENTIFYING, first.shown)
        val second = policy.step(detectFrame("ca_on_dl", 0.8), frameGood = true, now = 0.5)
        assertEquals(Policy.Shown.CLASSIFIED, second.shown)
        assertEquals(Policy.CaptureReason.TYPED, policy.state.hold?.reason)
        assertEquals(Policy.CaptureReason.TYPED, policy.captureDue(0.5 + HOLD))
        assertNotNull(policy.lastDecision)
    }
}

// Health cards

/**
 * The scan without the camera: each answer decided with the vote rule and stepped
 * through the policy, 0.5 s apart.
 */
private class Scan(documentType: DocumentType?) {
    var policy: Policy =
        if (documentType != null) Policy(documentType) else Policy(picked = null, health = HealthPolicy.STRICT)
    var steps: List<Policy.Step> = emptyList()

    fun run(answers: List<DetectOutcome>, start: Double = 0.0): Scan {
        steps = answers.mapIndexed { i, outcome -> policy.step(outcome, frameGood = true, now = start + i * 0.5) }
        return this
    }

    val last: Policy.Step get() = steps.last()
}

private fun card(top3: List<Pair<String, Double>>, id: String? = null): DetectOutcome = answer(
    id = id,
    confidence = top3.firstOrNull()?.second ?: 0.0,
    top3 = top3,
)

/** A health card the classifier names itself. */
private val apiHealth = card(listOf("ca_on_hc" to 0.9, "ca_on_dl" to 0.05), id = "ca_on_hc")

/** Below the classifier's own threshold, but a clear leader: a strong vote after 4 frames. */
private val strongHealth = card(listOf("ca_on_hc" to 0.4, "ca_on_dl" to 0.1))

/** Leads, but too close to the second guess to be strong. */
private val weakHealth = card(listOf("ca_on_hc" to 0.3, "ca_mb_id" to 0.25))

/** Leads, but under the vote floor: only first in the window. */
private val faintHealth = card(listOf("ca_on_hc" to 0.15, "ca_on_dl" to 0.1))

/** A card the classifier can't type, its faint first guess a licence. */
private val faintLicence = card(listOf("ca_on_dl" to 0.1, "ca_on_hc" to 0.05))

private fun times(n: Int, outcome: DetectOutcome): List<DetectOutcome> = List(n) { outcome }

private val strictTypes = listOf(DocumentType.DRIVERS_LICENSE, DocumentType.ID_CARD)

class ClassifierHealthCardTest {
    @Test
    fun `health card votes count only under the strict policy`() {
        assertTrue(Policy.voteAllows("ca_on_hc", HealthPolicy.STRICT, DocumentGroup.NATIONAL))
        assertTrue(Policy.voteAllows("ca_on_hc", HealthPolicy.STRICT, null))
        assertTrue(Policy.voteAllows("ca_on_hc", HealthPolicy.STRICT, DocumentGroup.DRIVERS_LICENCE))
        assertFalse(Policy.voteAllows("ca_on_hc", HealthPolicy.API_ONLY, DocumentGroup.NATIONAL))
        assertTrue(Policy.voteAllows("ca_on_dl", HealthPolicy.API_ONLY, DocumentGroup.DRIVERS_LICENCE))
        assertFalse(Policy.voteAllows("ca_on_dl", HealthPolicy.STRICT, null))
    }

    @Test
    fun `a health card the classifier names is blocked and never captured`() {
        for (type in strictTypes) {
            val scan = Scan(type)
            scan.run(times(20, apiHealth))
            assertEquals(Policy.Shown.IDENTIFYING, scan.steps[0].shown, "$type")
            for (s in scan.steps.drop(1)) {
                assertEquals(Policy.Shown.HEALTH_CARD, s.shown, "$type")
                assertNull(s.capture, "$type")
                assertNull(s.mismatch, "$type")
                assertNull(s.state.hold, "$type")
                assertEquals(Policy.ShownDoc("ca_on_hc", TypeSource.API, TypeStrength.STRONG), s.state.doc, "$type")
            }
        }
    }

    @Test
    fun `a health card the classifier names is blocked even under the API only policy`() {
        val scan = Scan(null)
        scan.policy = Policy(picked = DocumentGroup.PERMANENT_RESIDENT, health = HealthPolicy.API_ONLY)
        scan.run(times(12, apiHealth))
        assertTrue(scan.steps.drop(1).all { it.shown == Policy.Shown.HEALTH_CARD && it.capture == null })
    }

    @Test
    fun `under the API only policy a strong health card vote is not blocked`() {
        val scan = Scan(null)
        scan.policy = Policy(picked = DocumentGroup.PERMANENT_RESIDENT, health = HealthPolicy.API_ONLY)
        scan.run(times(8, strongHealth))
        assertTrue(scan.steps.all { it.shown != Policy.Shown.HEALTH_CARD && it.state.doc == null })
    }

    @Test
    fun `a strong health card vote is blocked`() {
        for (type in strictTypes) {
            val scan = Scan(type)
            scan.run(times(12, strongHealth))
            assertEquals(Policy.Shown.HEALTH_CARD, scan.last.shown, "$type")
            assertEquals(Policy.ShownDoc("ca_on_hc", TypeSource.VOTE, TypeStrength.STRONG), scan.last.state.doc, "$type")
            assertTrue(scan.steps.all { it.capture == null }, "$type")
        }
    }

    @Test
    fun `a weak health card vote holds auto capture`() {
        for (type in strictTypes) {
            val scan = Scan(type)
            scan.run(times(12, weakHealth))
            assertTrue(12 * 0.5 > UNTYPED)
            assertTrue(scan.steps.all { it.capture == null }, "$type")
            assertEquals(Policy.Shown.IDENTIFYING, scan.last.shown, "$type")
            assertNull(scan.last.chip, "$type")
            assertEquals(Policy.ShownDoc("ca_on_hc", TypeSource.VOTE, TypeStrength.WEAK), scan.last.state.doc, "$type")
        }
    }

    @Test
    fun `a health card leading below the floor holds the untyped capture`() {
        for (type in strictTypes) {
            val scan = Scan(type)
            scan.run(times(18, faintHealth))
            assertTrue(scan.steps.all { it.capture == null && it.state.hold == null }, "$type")
            assertTrue(scan.steps.all { it.shown == Policy.Shown.IDENTIFYING }, "$type")
        }
    }

    @Test
    fun `once another type leads the untyped capture goes ahead`() {
        for (type in strictTypes) {
            val scan = Scan(type)
            scan.run(times(10, faintHealth))
            assertTrue(scan.steps.all { it.capture == null }, "$type")
            scan.run(times(6, faintLicence), start = 5.0)
            assertNull(scan.steps[0].state.hold, "$type: the health card still leads 4 of 5")
            assertEquals(Policy.CaptureReason.UNTYPED, scan.steps[2].state.hold?.reason, "$type: the licence now leads 3 of 5")
            assertTrue(scan.steps.take(5).all { it.capture == null }, "$type")
            assertEquals(Policy.CaptureReason.UNTYPED, scan.steps[5].capture, "$type")
        }
    }

    @Test
    fun `a services card the classifier names is blocked as a health card`() {
        val scan = Scan(DocumentType.DRIVERS_LICENSE)
        scan.run(times(12, card(listOf("ca_bc_id" to 0.9, "ca_bc_dl_bcsc" to 0.05), id = "ca_bc_id")))
        assertTrue(scan.steps.drop(1).all { it.shown == Policy.Shown.HEALTH_CARD && it.capture == null })
    }

    @Test
    fun `the combined licence class is not a health card and is captured`() {
        val scan = Scan(DocumentType.DRIVERS_LICENSE)
        scan.run(times(12, card(listOf("ca_bc_dl_bcsc" to 0.9, "ca_bc_id" to 0.05), id = "ca_bc_dl_bcsc")))
        assertTrue(scan.steps.all { it.shown != Policy.Shown.HEALTH_CARD })
        assertTrue(scan.steps.any { it.capture != null })
    }

    @Test
    fun `no pick a strong health card vote is blocked too`() {
        val scan = Scan(null)
        assertEquals(Policy.Shown.HEALTH_CARD, scan.run(times(8, strongHealth)).last.shown)
    }

    @Test
    fun `a weak health card vote that turns strong is blocked`() {
        val scan = Scan(DocumentType.ID_CARD)
        scan.run(times(4, weakHealth))
        assertTrue(scan.steps.all { it.capture == null })
        scan.run(times(5, strongHealth), start = 2.0)
        assertEquals(Policy.Shown.HEALTH_CARD, scan.last.shown)
        assertTrue(scan.steps.all { it.capture == null })
    }

    @Test
    fun `a weak health card vote gives way when another type wins`() {
        val scan = Scan(DocumentType.ID_CARD)
        scan.run(times(4, weakHealth))
        scan.run(times(5, card(listOf("ca_mb_id" to 0.9), id = "ca_mb_id")), start = 2.0)
        assertEquals(Policy.Shown.CLASSIFIED, scan.last.shown)
        assertEquals(Policy.CaptureReason.TYPED, scan.last.capture)
        assertEquals("ca_mb_id", scan.last.state.doc?.id)
    }

    @Test
    fun `a health card leads the window when no other ID leads more ties included`() {
        fun v(id: String?) = VoteEntry(id, 0.1)
        assertTrue(Policy.healthLeads(listOf(v("ca_on_hc"), v("ca_on_dl"), v("us_ga_dl"), v(null))))
        assertFalse(Policy.healthLeads(listOf(v("ca_on_hc"), v("ca_on_dl"), v("ca_on_dl"))))
        assertFalse(
            Policy.healthLeads(listOf(v("ca_on_hc"), v("ca_qc_hc"), v("ca_on_dl"), v("ca_on_dl"))),
            "the best single id, not the kind's total",
        )
        assertFalse(Policy.healthLeads(listOf(v(null))))
        assertFalse(Policy.healthLeads(emptyList()))
    }

    @Test
    fun `API only picks ignore a weak or faint health card lead`() {
        for (answer in listOf(weakHealth, faintHealth)) {
            val scan = Scan(null)
            scan.policy = Policy(picked = DocumentGroup.MILITARY, health = HealthPolicy.API_ONLY)
            scan.run(times(14, answer))
            assertTrue(scan.steps.any { it.capture == Policy.CaptureReason.UNTYPED }, "$answer")
        }
    }

    @Test
    fun `a blocked health card keeps its warning over quality guidance until it leaves`() {
        val scan = Scan(DocumentType.DRIVERS_LICENSE)
        scan.run(times(3, apiHealth))
        // The window still puts the card first, but this answer confirms nothing.
        val fuzzy = card(listOf("ca_on_hc" to 0.3, "ca_on_dl" to 0.1))
        scan.run(listOf(fuzzy), start = 1.5)
        assertEquals(Policy.Shown.HEALTH_CARD, scan.last.shown)
        assertNull(scan.last.capture)
        val blurred = scan.policy.step(fuzzy, frameGood = false, now = 4.0)
        assertEquals(Policy.Shown.HEALTH_CARD, blurred.shown)
        assertNull(blurred.capture)
        val gone = scan.policy.step(DetectOutcome.Answer(DetectAnswer(present = false)), frameGood = true, now = 4.5)
        assertEquals(Policy.Shown.NO_ID, gone.shown)
        assertNull(gone.state.doc)
    }

    @Test
    fun `a health card never gets the document chip`() {
        val scan = Scan(DocumentType.DRIVERS_LICENSE)
        scan.run(times(3, apiHealth))
        assertEquals(Policy.Shown.HEALTH_CARD, scan.last.shown)
        assertNull(scan.last.chip)
    }
}
