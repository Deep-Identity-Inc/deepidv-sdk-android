package com.deepidv.internal.services.igaming

import com.deepidv.AntiCheatResult
import com.deepidv.FileInput
import com.deepidv.IPCheckResult
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.models.igaming.AntiCheatRequest
import com.deepidv.internal.models.igaming.AntiCheatResultWire
import com.deepidv.internal.models.igaming.IPCheckRequest
import com.deepidv.internal.models.igaming.IPCheckResultWire
import com.deepidv.internal.models.igaming.toAntiCheatResult
import com.deepidv.internal.models.igaming.toIPCheckResult
import com.deepidv.internal.services.workflow.requireSessionId
import com.deepidv.normalize
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The iGaming compliance checks: three one-shot POSTs against an existing
 * session, with no polling and no presign. The anti-cheat image goes inline as
 * base64.
 *
 * The SDK never creates the session; the host, or its backend, opens one on a
 * workflow that has the matching steps.
 *
 * Reading, downscaling and base64-encoding the image is CPU- and I/O-heavy, so it
 * runs on [workDispatcher] rather than the caller's (usually main) dispatcher.
 */
internal class IGamingService(
    private val api: ApiClient,
    private val codec: AntiCheatImageCodec = BitmapAntiCheatImageCodec,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

    /**
     * Runs the anti-cheat face check. The image is read without the generic
     * presign cap, fitted under the body limit by [AntiCheatImageNormalizer], and
     * sent as raw base64 with no `data:` prefix.
     */
    suspend fun checkAntiCheat(
        sessionId: String,
        image: FileInput,
        deviceFingerprint: String?,
    ): AntiCheatResult {
        requireSessionId(sessionId)
        val base64 = withContext(workDispatcher) {
            val normalized = AntiCheatImageNormalizer.normalize(
                bytes = image.normalize(),
                maxBase64Bytes = MAX_BASE64_IMAGE_BYTES,
                codec = codec,
            )
            Base64.Default.encode(normalized)
        }
        return api.post<AntiCheatRequest, AntiCheatResultWire>(
            path = "/v1/igaming/anti-cheat",
            body = AntiCheatRequest(
                sessionId = sessionId,
                image = base64,
                deviceFingerprint = deviceFingerprint,
            ),
        ).toAntiCheatResult()
    }

    /** Runs the VPN / proxy / Tor / datacenter check on [ipAddress]. */
    suspend fun checkVPN(sessionId: String, ipAddress: String): IPCheckResult =
        checkIP("/v1/igaming/vpn-detection", sessionId, ipAddress)

    /** Resolves [ipAddress] to a jurisdiction and checks it against the workflow. */
    suspend fun checkIPJurisdiction(sessionId: String, ipAddress: String): IPCheckResult =
        checkIP("/v1/igaming/ip-jurisdiction", sessionId, ipAddress)

    private suspend fun checkIP(path: String, sessionId: String, ipAddress: String): IPCheckResult {
        requireSessionId(sessionId)
        return api.post<IPCheckRequest, IPCheckResultWire>(
            path = path,
            body = IPCheckRequest(sessionId = sessionId, ipAddress = ipAddress),
        ).toIPCheckResult()
    }

    companion object {
        /**
         * The API's JSON body limit is 5 MB. The base64 image is capped just
         * under it, leaving headroom for the other body fields. Base64 is pure
         * ASCII, so its length is its size on the wire.
         */
        const val MAX_BASE64_IMAGE_BYTES = 5 * 1024 * 1024 - 4 * 1024
    }
}
