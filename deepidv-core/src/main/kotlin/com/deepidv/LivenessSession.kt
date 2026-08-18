package com.deepidv

/**
 * A liveness session, plus the short-lived credentials that let the device
 * stream to it.
 *
 * The credentials are minted by the backend and scoped to starting exactly one
 * liveness stream, which is why no Cognito identity pool or Amplify auth plugin
 * is needed anywhere in a host app. They last around fifteen minutes, so a
 * session is created immediately before it is used and never re-used afterwards.
 */
@InternalDeepIDVApi
data class LivenessSession(
    /** The session id the streaming challenge is started against. */
    val livenessSessionId: String,
    /** The AWS region the challenge streams to, e.g. `"us-east-1"`. */
    val region: String,
    /** The credentials the stream is signed with. */
    val credentials: Credentials,
    /**
     * When the session stops being usable, ISO-8601.
     *
     * Kept as the string the server sent. Nothing in the SDK compares it against
     * a clock — the backend is the authority on expiry, and a device whose clock
     * is wrong should not get to decide otherwise.
     */
    val expiresAt: String,
) {

    /** The STS triple, exactly as vended. */
    data class Credentials(
        val accessKeyId: String,
        val secretAccessKey: String,
        val sessionToken: String,
        /** When these credentials expire, ISO-8601. */
        val expiration: String,
    )
}
