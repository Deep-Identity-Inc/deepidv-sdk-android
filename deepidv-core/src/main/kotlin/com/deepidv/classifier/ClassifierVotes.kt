package com.deepidv.classifier

import com.deepidv.InternalDeepIDVApi

/** How a document type came to be confirmed. */
@InternalDeepIDVApi
enum class TypeSource {
    /** The classifier named it on consecutive frames. */
    API,

    /** Our vote over its ranked guesses confirmed it: a best guess. */
    VOTE,
}

/**
 * How far a confirmed type is trusted. [STRONG] and [MARGIN] are specific; [WEAK]
 * is trusted only as far as its kind.
 */
@InternalDeepIDVApi
enum class TypeStrength(
    /** For ranking a sticky document: higher is more trusted. */
    val rank: Int,
) {
    STRONG(2),
    MARGIN(1),
    WEAK(0),
}

/** One frame in the vote window: its best guess, that guess's confidence and its margin over the second guess. */
@InternalDeepIDVApi
data class VoteEntry(val id: String?, val confidence: Double, val margin: Double = 0.0)

/** A type that a frame or the vote window points at. */
@InternalDeepIDVApi
data class ScanDoc(
    val id: String?,
    val confidence: Double,
    /** Set when the vote confirmed it: how many frames agreed. */
    val votes: Int? = null,
)

/** What one classifier answer means for one frame, before the scan policy. */
@InternalDeepIDVApi
data class ScanDecision(
    val key: Key,
    val source: TypeSource? = null,
    val strength: TypeStrength? = null,
    val answer: DetectAnswer? = null,
    val doc: ScanDoc? = null,
    /** The best guess, when the classifier named no type. */
    val top: DetectAnswer.Candidate? = null,
) {
    enum class Key(val diagnosticName: String) {
        /** The call failed. */
        ERROR("error"),

        /** No card in the frame. */
        NO_ID("no_id"),

        /** The on-device quality check didn't pass for the frame that was sent. */
        QUALITY("quality"),

        /** A good card, type not (yet) confirmed. */
        IDENTIFYING("identifying"),

        /** A type is confirmed, by streak or by vote. */
        CLASSIFIED("classified"),
    }
}

/** The running memory behind [ClassifierVotes.decide]. */
@InternalDeepIDVApi
class ScanMemo {
    /** Failed calls in a row. */
    var errors: Int = 0

    /** The type the classifier named on the last good frame. */
    var lastType: String? = null

    /** How many good frames in a row named [lastType]. */
    var streak: Int = 0

    /** The last [ClassifierVotes.WINDOW] good frames, oldest first. */
    val votes: MutableList<VoteEntry> = mutableListOf()
}

/**
 * Turns one classifier answer into a per-frame decision: the classifier's own
 * streak, or a vote over the last few frames' ranked guesses.
 *
 * Ported from the web capture with the same rules and numbers, which were tuned
 * on real scans.
 */
@InternalDeepIDVApi
object ClassifierVotes {
    /** Frames in a row that must name the same type before it counts as confirmed. */
    const val CONFIRM_STREAK = 2

    /**
     * The vote window: a type is confirmed when it is the best guess on [NEED] of
     * the last [WINDOW] good frames, each at its floor or more.
     */
    const val WINDOW = 5
    const val NEED = 3

    /** The vote floor for a health card, which the health-card block is tuned on. */
    const val HEALTH_FLOOR = 0.2

    /**
     * The vote floor for every other card. An upright card mostly scores well above
     * this; a card turned upside down mostly scores below it for some wrong class.
     */
    const val NAMED_FLOOR = 0.5

    /**
     * A strong vote: the same id leads at least this many frames of the window,
     * with at least this mean confidence and mean margin over the second guess.
     */
    const val STRONG_VOTES = 4
    const val STRONG_MEAN_CONFIDENCE = 0.25
    const val STRONG_MEAN_MARGIN = 0.15

    /** A margin vote, just below a strong one: a known class, never a health card. */
    const val MARGIN_VOTES = 4
    const val MARGIN_MEAN_CONFIDENCE = 0.2
    const val MARGIN_MEAN_MARGIN = 0.15

    /** The confidence a frame's best guess [id] needs to vote. */
    fun floor(id: String): Double = if (DocumentClassCatalog.isHealthCard(id)) HEALTH_FLOOR else NAMED_FLOOR

    /** Frames in the window whose best guess is [id] at its floor or more. */
    fun agreeing(votes: List<VoteEntry>, id: String, floor: Double? = null): Int {
        val bar = floor ?: floor(id)
        return votes.count { it.id == id && it.confidence >= bar }
    }

    /** How strong a vote for [id] is, over every frame that put it first (at any confidence). */
    fun strength(votes: List<VoteEntry>, id: String): TypeStrength {
        val agree = votes.filter { it.id == id }
        if (agree.isEmpty()) return TypeStrength.WEAK
        val count = agree.size.toDouble()
        val confidence = agree.fold(0.0) { sum, v -> sum + v.confidence } / count
        val margin = agree.fold(0.0) { sum, v -> sum + v.margin } / count
        if (agree.size >= STRONG_VOTES && confidence >= STRONG_MEAN_CONFIDENCE && margin >= STRONG_MEAN_MARGIN) {
            return TypeStrength.STRONG
        }
        val marginVote = agree.size >= MARGIN_VOTES && confidence >= MARGIN_MEAN_CONFIDENCE &&
            margin >= MARGIN_MEAN_MARGIN && DocumentClassCatalog.kind(id) != null &&
            !DocumentClassCatalog.isHealthCard(id)
        return if (marginVote) TypeStrength.MARGIN else TypeStrength.WEAK
    }

    /**
     * The type the window confirms, or `null`. Each frame votes at its id's floor
     * unless [floor] is given; [allow] decides which ids may be confirmed.
     */
    fun tally(
        votes: List<VoteEntry>,
        need: Int = NEED,
        floor: Double? = null,
        allow: (String) -> Boolean,
    ): ScanDoc? {
        // Ordered by first appearance, so the answer never depends on hashing.
        val counts = LinkedHashMap<String, Pair<Int, Double>>()
        for (entry in votes) {
            val id = entry.id ?: continue
            if (!(entry.confidence >= (floor ?: floor(id)))) continue
            // The latest frame's confidence.
            counts[id] = ((counts[id]?.first ?: 0) + 1) to entry.confidence
        }
        for ((id, count) in counts) {
            if (count.first >= need && allow(id)) return ScanDoc(id, count.second, count.first)
        }
        return null
    }

    /**
     * One classifier answer to one decision. [memo] is updated in place.
     *
     * [frameGood] is whether the frame that was sent passed the on-device quality
     * check; a frame that didn't neither extends a streak nor votes. [allow] is
     * whether the vote may confirm a given id (see [ClassifierScanPolicy.voteAllows]).
     */
    fun decide(
        outcome: DetectOutcome,
        frameGood: Boolean,
        memo: ScanMemo,
        allow: (String) -> Boolean,
    ): ScanDecision {
        val answer = (outcome as? DetectOutcome.Answer)?.answer
        if (answer == null) {
            memo.errors += 1
            memo.streak = 0
            return ScanDecision(ScanDecision.Key.ERROR)
        }
        memo.errors = 0
        if (!answer.present) {
            // The card left the frame: earlier votes may be another card's.
            memo.votes.clear()
            memo.streak = 0
            return ScanDecision(ScanDecision.Key.NO_ID, answer = answer)
        }
        if (!frameGood) {
            memo.streak = 0
            return ScanDecision(ScanDecision.Key.QUALITY, answer = answer)
        }

        val doc = answer.documentType ?: DetectAnswer.DocumentTypeGuess(id = null, confidence = 0.0)
        val top = doc.top3.firstOrNull()
        val second = if (doc.top3.size > 1) doc.top3[1].confidence else 0.0
        memo.votes.add(
            if (top != null) VoteEntry(top.id, top.confidence, margin = top.confidence - second)
            else VoteEntry(null, 0.0),
        )
        if (memo.votes.size > WINDOW) memo.votes.removeAt(0)

        val named = ScanDoc(doc.id, doc.confidence)
        val docId = doc.id
        if (docId != null) {
            memo.streak = if (docId == memo.lastType) memo.streak + 1 else 1
            memo.lastType = docId
            if (memo.streak >= CONFIRM_STREAK) {
                return ScanDecision(
                    ScanDecision.Key.CLASSIFIED,
                    source = TypeSource.API,
                    strength = TypeStrength.STRONG,
                    answer = answer,
                    doc = named,
                )
            }
        } else {
            memo.lastType = null
            memo.streak = 0
        }
        val voted = tally(memo.votes, allow = allow)
        val votedId = voted?.id
        if (voted != null && votedId != null) {
            return ScanDecision(
                ScanDecision.Key.CLASSIFIED,
                source = TypeSource.VOTE,
                strength = strength(memo.votes, votedId),
                answer = answer,
                doc = voted,
            )
        }
        if (docId != null) {
            return ScanDecision(ScanDecision.Key.IDENTIFYING, source = TypeSource.API, answer = answer, doc = named)
        }
        return ScanDecision(ScanDecision.Key.IDENTIFYING, answer = answer, top = top)
    }
}
