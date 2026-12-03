package com.deepidv.classifier

import com.deepidv.DocumentType
import com.deepidv.InternalDeepIDVApi

/**
 * What one classifier answer means for the scan of a card front: what to show,
 * whether to take the photo, and whether to give up on the classifier.
 *
 * Pure and clock-free (the caller passes `now`, in seconds on any monotonic
 * clock), so the rules are deterministic under test. Ported from the web capture
 * with the same rules and numbers. Card fronts and passport photo pages are
 * scanned; card backs never reach the classifier.
 *
 * The model has no passport class, so a passport page is captured as the web
 * captures it: once the classifier has seen a good page for
 * [PASSPORT_CAPTURE_DELAY], with no hold after. A card the classifier names in the
 * passport step (a licence or an ID card) is never captured automatically: the
 * warning shows until it leaves the frame, and the shutter still works.
 */
@InternalDeepIDVApi
class ClassifierScanPolicy(
    /** The group the user picked. */
    val picked: DocumentGroup?,
    val health: HealthPolicy,
) {
    constructor(documentType: DocumentType) : this(
        picked = DocumentClassCatalog.groupFor(documentType),
        health = DocumentClassCatalog.healthPolicy(documentType),
    )

    val memo: ScanMemo = ScanMemo()

    var state: State = State()
        private set

    /** The latest answer's decision, or `null` before the first. */
    var lastDecision: ScanDecision? = null
        private set

    /** Why the photo is being taken. */
    enum class CaptureReason {
        TYPED,
        VOTED,
        UNTYPED,

        /** A passport page, good for [PASSPORT_CAPTURE_DELAY]. */
        PASSPORT,
    }

    /** A capture waiting out [HOLD_DURATION]: for which type (`null` when untyped), why, and since when. */
    data class Hold(val key: String?, val reason: CaptureReason, val since: Double)

    /** The document the scan names, and how far it is trusted. */
    data class ShownDoc(val id: String, val source: TypeSource, val strength: TypeStrength) {
        /** The classifier's own type above a strong vote above a margin vote above a weak one. */
        val rank: Int get() = if (source == TypeSource.API) 3 else strength.rank
    }

    data class State(
        /** Failed calls in a row. */
        val failures: Int = 0,
        /** Since when the card has been good enough to photograph, or `null`. */
        val goodSince: Double? = null,
        /**
         * The sticky document: kept from its first confirmation until the card
         * leaves the frame or fewer than [ClassifierVotes.NEED] of the recent
         * frames still put it first. For the same id it only moves up in trust, so
         * the name doesn't flicker between specific and general.
         */
        val doc: ShownDoc? = null,
        /** The capture being held, or `null`. */
        val hold: Hold? = null,
        /** A card the classifier named in the passport step: auto-capture stays off until the card leaves the frame. */
        val cardInPassport: Mismatch? = null,
    )

    /** What the guidance shows for one answer. */
    enum class Shown {
        ERROR,
        NO_ID,
        QUALITY,
        IDENTIFYING,
        CLASSIFIED,

        /** The classifier named another kind of document than the one picked. */
        MISMATCH,

        /** A health card, which can't be used. */
        HEALTH_CARD,
    }

    /** The document chip: confirmed ([pending] false) or a first guess. */
    data class Chip(val doc: ShownDoc, val pending: Boolean)

    /** Another kind of document than the one picked, as the classifier named it. */
    data class Mismatch(val id: String, val group: DocumentGroup)

    data class Step(
        val shown: Shown,
        val chip: Chip?,
        /** Advisory: the card is still captured, as untyped. */
        val mismatch: Mismatch?,
        /** The photo is due now. */
        val capture: CaptureReason?,
        /** Why the classifier gives up, or `null`. */
        val fallback: String?,
        val state: State,
    )

    /** Per-capture context. */
    data class Context(
        /** The group the user picked, or `null`. */
        val picked: DocumentGroup?,
        val health: HealthPolicy,
        val now: Double,
        /** The vote window after this answer: keeps or drops the sticky document. */
        val votes: List<VoteEntry> = emptyList(),
        /** The card looks upside down: no hold and no capture until that clears. */
        val wrongWay: Boolean = false,
    ) {
        /** A passport page is being scanned. */
        val passport: Boolean get() = picked == DocumentGroup.PASSPORT
    }

    enum class HealthVerdict {
        /** Never photographed automatically; the warning shows. */
        BLOCKED,

        /** Auto-capture waits on "Checking your ID...". */
        SUSPECTED,
    }

    /** The confirmed document a decision names, as sent with the photo. */
    data class Confirmed(
        val id: String,
        val confidence: Double,
        val kind: DocumentClassKind?,
        val group: DocumentGroup?,
        val source: TypeSource,
        val strength: TypeStrength,
        val top3: List<DetectAnswer.Candidate>,
        val votes: Int,
        val modelVersion: String?,
        /** How the frames were turned before they were sent: 0 or 180. */
        val captureRotation: Int,
    )

    /**
     * Decides one answer and steps the scan.
     *
     * [frameGood] is whether the frame that was sent passed the on-device quality
     * check; [wrongWay] whether the upside-down check is holding capture.
     */
    fun step(outcome: DetectOutcome, frameGood: Boolean, now: Double, wrongWay: Boolean = false): Step {
        val picked = picked
        val health = health
        val decision = ClassifierVotes.decide(outcome, frameGood, memo) { voteAllows(it, health, picked) }
        val context = Context(picked, health, now, memo.votes.toList(), wrongWay)
        val step = step(state, decision, outcome, context)
        state = step.state
        lastDecision = decision
        return step
    }

    /** The photo is due at [now]: the hold has run its full length. */
    fun captureDue(now: Double): CaptureReason? = holdDue(state, now)

    /** The confirmed classification of the latest decision, for the submission. */
    fun confirmed(decision: ScanDecision, captureRotation: Int = 0): Confirmed? =
        confirmed(decision, memo, state.doc, captureRotation)

    companion object {
        /** A well-framed card the classifier can't type is captured anyway once it has been good this long (plus [HOLD_DURATION]). */
        const val UNTYPED_CAPTURE_DELAY = 5.0

        /** A passport page is captured once it has been good this long, with no hold. */
        const val PASSPORT_CAPTURE_DELAY = 1.5

        /** How long a capture is held, with the card staying good and the same type leading, before the photo is taken. */
        const val HOLD_DURATION = 1.2

        /** Failed calls in a row after which the classifier is switched off for the rest of the capture. */
        const val FALLBACK_AFTER = 3

        /**
         * Whether the vote may confirm [id]: a class of the picked group, or a
         * health card under the strict policy whatever was picked.
         */
        fun voteAllows(id: String, health: HealthPolicy, picked: DocumentGroup?): Boolean {
            if (DocumentClassCatalog.isHealthCard(id)) return health == HealthPolicy.STRICT
            if (picked == null) return false
            return DocumentClassCatalog.groupOf(id) == picked
        }

        /**
         * What a sticky health card means: blocked when the classifier named it, or
         * (strict only) on a strong vote; suspected on a weaker vote.
         */
        fun healthVerdict(doc: ShownDoc?, health: HealthPolicy): HealthVerdict? {
            if (doc == null || !DocumentClassCatalog.isHealthCard(doc.id)) return null
            if (doc.source == TypeSource.API) return HealthVerdict.BLOCKED
            if (health != HealthPolicy.STRICT) return null
            return if (doc.strength == TypeStrength.STRONG) HealthVerdict.BLOCKED else HealthVerdict.SUSPECTED
        }

        /**
         * Whether a health card is the window's best guess, at any confidence: no
         * other id leads more of its frames (a tie counts as leading).
         */
        fun healthLeads(votes: List<VoteEntry>): Boolean {
            val counts = HashMap<String, Int>()
            for (id in votes.mapNotNull { it.id }) counts[id] = (counts[id] ?: 0) + 1
            var health = 0
            var other = 0
            for ((id, count) in counts) {
                if (DocumentClassCatalog.isHealthCard(id)) health = maxOf(health, count) else other = maxOf(other, count)
            }
            return health > 0 && health >= other
        }

        /** The photo is due: a hold has lasted [HOLD_DURATION]. */
        fun holdDue(state: State, now: Double): CaptureReason? {
            val hold = state.hold ?: return null
            if (hold.reason == CaptureReason.PASSPORT) return CaptureReason.PASSPORT
            if (!reached(now - hold.since, HOLD_DURATION)) return null
            return hold.reason
        }

        /** One answer, decided, to what the scan shows and does. */
        fun step(previous: State, decision: ScanDecision, outcome: DetectOutcome, context: Context): Step {
            var step = stepOf(previous, decision, outcome, context)
            if (context.passport && decision.key != ScanDecision.Key.NO_ID) {
                step = step.copy(
                    state = step.state.copy(cardInPassport = step.state.cardInPassport ?: previous.cardInPassport),
                )
            }
            val card = step.state.cardInPassport
            if (card != null) {
                // A card held up for a passport: warn, and never photograph it automatically.
                return step.copy(
                    shown = if (step.shown != Shown.ERROR) Shown.MISMATCH else step.shown,
                    chip = null,
                    mismatch = card,
                    capture = null,
                    state = step.state.copy(hold = null, goodSince = null),
                )
            }
            // A card that looks upside down would be photographed upside down: wait.
            val hold = if (context.wrongWay) null else nextHold(previous.hold, step, context)
            val held = step.copy(state = step.state.copy(hold = hold))
            return held.copy(capture = if (context.wrongWay) null else holdDue(held.state, context.now))
        }

        /** The confirmed document [decision] names. The sticky [shown] document's trust wins for the same id, because that is what the user was shown. */
        fun confirmed(
            decision: ScanDecision,
            memo: ScanMemo,
            shown: ShownDoc?,
            captureRotation: Int = 0,
        ): Confirmed? {
            val doc = decision.doc ?: return null
            val id = doc.id ?: return null
            val same = if (shown?.id == id) shown else null
            return Confirmed(
                id = id,
                confidence = doc.confidence,
                kind = DocumentClassCatalog.kind(id),
                group = DocumentClassCatalog.groupOf(id),
                source = same?.source ?: decision.source ?: TypeSource.API,
                strength = same?.strength ?: decision.strength ?: TypeStrength.WEAK,
                top3 = decision.answer?.documentType?.top3 ?: emptyList(),
                votes = ClassifierVotes.agreeing(memo.votes, id),
                modelVersion = decision.answer?.modelVersion,
                captureRotation = captureRotation,
            )
        }

        // Internals

        /** Compares elapsed time to a threshold, forgiving floating-point dust. */
        private fun reached(elapsed: Double, threshold: Double): Boolean = elapsed >= threshold - 1e-9

        private fun base(state: State, shown: Shown): Step {
            val chip = state.doc?.let { doc ->
                if (DocumentClassCatalog.isHealthCard(doc.id)) null else Chip(doc, pending = false)
            }
            return Step(
                shown = shown,
                chip = chip,
                mismatch = null,
                capture = null,
                fallback = null,
                state = state.copy(hold = null),
            )
        }

        /** The sticky document after this answer. */
        private fun nextDoc(
            previous: ShownDoc?,
            confirmed: ShownDoc?,
            decision: ScanDecision,
            votes: List<VoteEntry>,
        ): ShownDoc? {
            if (decision.key == ScanDecision.Key.NO_ID) return null
            if (confirmed != null) {
                if (previous != null && previous.id == confirmed.id && previous.rank > confirmed.rank) return previous
                return confirmed
            }
            if (previous == null) return null
            return if (ClassifierVotes.agreeing(votes, previous.id) >= ClassifierVotes.NEED) previous else null
        }

        /**
         * The hold after this answer. It goes on while the card stays good
         * (checking, confirmed or under the advisory mismatch, never a health card)
         * with the same leading type; an untyped hold may turn typed. Anything else
         * cancels it. A capture asked for with no hold running starts one.
         */
        private fun nextHold(previous: Hold?, step: Step, context: Context): Hold? {
            val trigger = step.capture
            val leading = step.state.doc?.id
            val good = step.shown in setOf(Shown.IDENTIFYING, Shown.CLASSIFIED, Shown.MISMATCH) &&
                healthVerdict(step.state.doc, context.health) == null
            if (previous != null && good && (previous.key == null || previous.key == leading)) {
                if (previous.key == leading) return previous
                return Hold(key = leading, reason = trigger ?: previous.reason, since = previous.since)
            }
            if (!good || trigger == null) return null
            return Hold(key = leading, reason = trigger, since = context.now)
        }

        private fun stepOf(previous: State, decision: ScanDecision, outcome: DetectOutcome, context: Context): Step {
            if (decision.key == ScanDecision.Key.ERROR) {
                // A failed call says nothing about the card: the document stays.
                val state = previous.copy(failures = previous.failures + 1, goodSince = null)
                val step = base(state, Shown.ERROR)
                if (state.failures < FALLBACK_AFTER) return step
                val last = if (outcome is DetectOutcome.Failure && outcome.status != 0) {
                    "HTTP ${outcome.status}"
                } else {
                    "network error"
                }
                return step.copy(fallback = "classifier failed ${state.failures} times in a row (last: $last)")
            }

            val votes = context.votes
            val docId = decision.doc?.id
            val source = decision.source ?: TypeSource.API
            val key = if (decision.key == ScanDecision.Key.CLASSIFIED && docId == null) {
                ScanDecision.Key.IDENTIFYING
            } else {
                decision.key
            }

            if (key != ScanDecision.Key.IDENTIFYING && key != ScanDecision.Key.CLASSIFIED) {
                val doc = nextDoc(previous.doc, null, decision, votes)
                // A blocked health card keeps its warning over the quality guidance until it leaves the frame.
                val shown = if (key != ScanDecision.Key.NO_ID && healthVerdict(doc, context.health) == HealthVerdict.BLOCKED) {
                    Shown.HEALTH_CARD
                } else if (key == ScanDecision.Key.NO_ID) {
                    Shown.NO_ID
                } else {
                    Shown.QUALITY
                }
                return base(State(failures = 0, goodSince = null, doc = doc), shown)
            }

            val goodSince = previous.goodSince ?: context.now
            if (key == ScanDecision.Key.CLASSIFIED && docId != null) {
                val confirmed = ShownDoc(docId, source, decision.strength ?: TypeStrength.WEAK)
                val doc = nextDoc(previous.doc, confirmed, decision, votes)
                val state = State(failures = 0, goodSince = goodSince, doc = doc)
                when (healthVerdict(doc, context.health)) {
                    HealthVerdict.BLOCKED -> return base(state, Shown.HEALTH_CARD)
                    HealthVerdict.SUSPECTED -> return base(state, Shown.IDENTIFYING)
                    null -> Unit
                }
                val picked = context.picked
                val seen = DocumentClassCatalog.groupOf(docId)
                if (source == TypeSource.API && picked != null && seen != null && seen != picked) {
                    // The classifier itself named another kind of document (a vote is
                    // never enough to claim this). Its type isn't taken: the card goes
                    // on as untyped, under an advisory note, except for the ID card /
                    // licence confusion, which says nothing.
                    val mismatch = if (DocumentClassCatalog.isIdCardLicenceMixup(docId, picked)) null else Mismatch(docId, seen)
                    if (context.passport && mismatch != null) {
                        val step = base(State(failures = 0, goodSince = null, doc = null), Shown.MISMATCH)
                        return step.copy(
                            mismatch = mismatch,
                            chip = null,
                            state = step.state.copy(cardInPassport = mismatch),
                        )
                    }
                    return untypedStep(decision, context, goodSince, doc = null, mismatch = mismatch)
                }
                return base(state, Shown.CLASSIFIED).copy(
                    capture = if (source == TypeSource.VOTE) CaptureReason.VOTED else CaptureReason.TYPED,
                )
            }

            val doc = nextDoc(previous.doc, null, decision, votes)
            return untypedStep(decision, context, goodSince, doc = doc, mismatch = null)
        }

        /**
         * A good card with no type to capture by: captured once it has been good for
         * [UNTYPED_CAPTURE_DELAY] (a passport page: [PASSPORT_CAPTURE_DELAY]), unless
         * a health card holds it.
         */
        private fun untypedStep(
            decision: ScanDecision,
            context: Context,
            goodSince: Double,
            doc: ShownDoc?,
            mismatch: Mismatch?,
        ): Step {
            val state = State(failures = 0, goodSince = goodSince, doc = doc)
            val verdict = healthVerdict(doc, context.health)
            if (verdict != null) {
                // A health card still held by the vote window: no untyped capture behind its back.
                return base(state, if (verdict == HealthVerdict.BLOCKED) Shown.HEALTH_CARD else Shown.IDENTIFYING)
            }
            var step = base(state, if (mismatch == null) Shown.IDENTIFYING else Shown.MISMATCH)
            val healthHold = context.health == HealthPolicy.STRICT && healthLeads(context.votes)
            val delay = if (context.passport) PASSPORT_CAPTURE_DELAY else UNTYPED_CAPTURE_DELAY
            val ready = !healthHold && reached(context.now - goodSince, delay)
            step = step.copy(
                capture = if (ready) (if (context.passport) CaptureReason.PASSPORT else CaptureReason.UNTYPED) else null,
                mismatch = mismatch,
            )
            val id = decision.doc?.id
            if (step.chip == null && mismatch == null && id != null) {
                step = step.copy(
                    chip = Chip(ShownDoc(id, decision.source ?: TypeSource.API, TypeStrength.WEAK), pending = true),
                )
            }
            return step
        }
    }
}
