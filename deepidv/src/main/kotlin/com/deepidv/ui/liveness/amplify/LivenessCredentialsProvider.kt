@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.liveness.amplify

import aws.smithy.kotlin.runtime.time.Instant
import com.amplifyframework.auth.AWSCredentials
import com.amplifyframework.auth.AWSCredentialsProvider
import com.amplifyframework.auth.AWSTemporaryCredentials
import com.amplifyframework.auth.AuthException
import com.amplifyframework.core.Consumer
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessSession

/**
 * Serves the credentials our backend already vended, instead of going and
 * fetching some.
 *
 * This is the whole reason a host app needs no Cognito identity pool, no
 * `Amplify.configure()` and no auth plugin: the detector will take any
 * credentials provider it is handed, and ours simply hands back the STS triple
 * that came with the session. There is nothing to fail, so `onError` is never
 * called.
 *
 * The temporary credentials type is not optional. It is the only one that
 * carries a session token, and without the token the request signature is
 * rejected.
 */
internal class LivenessCredentialsProvider(
    private val credentials: LivenessSession.Credentials,
) : AWSCredentialsProvider<AWSCredentials> {

    override fun fetchAWSCredentials(
        onSuccess: Consumer<AWSCredentials>,
        onError: Consumer<AuthException>,
    ) {
        onSuccess.accept(temporaryCredentials())
    }

    // `expiration` is the only way to construct these — the non-deprecated
    // `expiresAt` is derived from it and has no setter.
    @Suppress("DEPRECATION")
    private fun temporaryCredentials(): AWSTemporaryCredentials = AWSTemporaryCredentials(
        accessKeyId = credentials.accessKeyId,
        secretAccessKey = credentials.secretAccessKey,
        sessionToken = credentials.sessionToken,
        expiration = parseExpiration(credentials.expiration),
    )
}

/**
 * Reads the vended expiry, falling back to the far future rather than failing.
 *
 * A malformed timestamp must not sink an otherwise-valid check. The credentials
 * were minted by our backend seconds ago, they are validated server-side, and
 * they are used exactly once — a client-side expiry that cannot be parsed is a
 * cosmetic problem, and refusing to run the check over it would not be.
 *
 * One parse covers both shapes we see, with and without fractional seconds.
 */
internal fun parseExpiration(iso: String): Instant =
    runCatching { Instant.fromIso8601(iso) }.getOrDefault(Instant.MAX_VALUE)
