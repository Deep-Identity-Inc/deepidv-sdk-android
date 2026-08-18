@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.internal.models

import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessSession
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The create-session response exactly as it comes off the wire.
 *
 * This endpoint pair speaks snake_case while the rest of the API speaks camel,
 * so every field carries its own [SerialName] rather than leaning on a global
 * naming strategy that would then be wrong everywhere else.
 */
@Serializable
internal data class LivenessSessionWire(
    @SerialName("liveness_session_id") val livenessSessionId: String,
    val region: String,
    val credentials: CredentialsWire,
    @SerialName("expires_at") val expiresAt: String,
) {

    @Serializable
    internal data class CredentialsWire(
        @SerialName("access_key_id") val accessKeyId: String,
        @SerialName("secret_access_key") val secretAccessKey: String,
        @SerialName("session_token") val sessionToken: String,
        val expiration: String,
    )
}

/** The empty object the create-session endpoint expects as its body. */
@Serializable
internal object EmptyBody

internal fun LivenessSessionWire.toSession(): LivenessSession = LivenessSession(
    livenessSessionId = livenessSessionId,
    region = region,
    credentials = LivenessSession.Credentials(
        accessKeyId = credentials.accessKeyId,
        secretAccessKey = credentials.secretAccessKey,
        sessionToken = credentials.sessionToken,
        expiration = credentials.expiration,
    ),
    expiresAt = expiresAt,
)
