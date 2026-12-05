package com.deepidv

/**
 * The outcome of an iGaming IP check. The VPN-detection and IP-jurisdiction
 * checks answer with the same shape.
 *
 * [action] is not constrained by the API schema on these endpoints, so it stays
 * a raw string. [verdict] decodes leniently, and an unknown value folds into
 * [Verdict.Unknown].
 */
data class IPCheckResult(
    /** The check verdict. */
    val verdict: Verdict,
    /** The workflow policy's action, such as `"allow"` or `"block"`, as the server sent it. */
    val action: String,
    /**
     * Free-form supporting detail: country codes, provider names, reasons.
     * Every value is stringified from the JSON the server sent. A nested object
     * or array reads as `"<unsupported>"`, and a JSON `null` as `"null"`.
     */
    val evidence: Map<String, String>,
    /** Present when the workflow escalates a hit instead of blocking it. */
    val escalation: Escalation?,
) {

    /** The check verdict. Wire values are uppercase: `HIT`, `CLEAR`, `UNAVAILABLE`. */
    sealed interface Verdict {
        /** The IP tripped the check: a VPN, proxy, Tor or datacenter IP, or an ineligible jurisdiction. */
        data object Hit : Verdict

        /** The IP passed. */
        data object Clear : Verdict

        /** The check could not run, for example on input that is not an IPv4 address. */
        data object Unavailable : Verdict

        /** A wire value this SDK version does not know yet. */
        data class Unknown(val raw: String) : Verdict
    }

    /** The escalation the workflow attached when it routed a hit to manual handling. */
    data class Escalation(
        /** The routing outcome, such as `"ESCALATE"`. */
        val decision: String,
        /** The kind of escalation the workflow chose, such as `"step-up"`. */
        val type: String,
        /** The human-readable cause, such as `"datacenter ip"`. */
        val reason: String,
    )
}
