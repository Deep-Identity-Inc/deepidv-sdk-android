package com.deepidv.internal.services.reverification

import com.deepidv.ConflictInfo
import com.deepidv.CustomLivenessSession
import com.deepidv.DeepIDVException
import com.deepidv.LivenessUploadUrls
import com.deepidv.ReVerificationServicing
import com.deepidv.ReVerificationSession
import com.deepidv.ReVerifyOutcome
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.Auth
import com.deepidv.internal.http.RequestOptions
import com.deepidv.internal.json.DeepIDVJson
import com.deepidv.internal.models.EmptyBody
import com.deepidv.internal.models.liveness.LivenessUploadUrlsWire
import com.deepidv.internal.models.liveness.toUrls
import com.deepidv.internal.models.reverification.CreateReVerificationBody
import com.deepidv.internal.models.reverification.ReVerificationSessionWire
import com.deepidv.internal.models.reverification.ReVerificationStartWire
import com.deepidv.internal.models.reverification.ReVerificationUploadUrlBody
import com.deepidv.internal.models.reverification.ReVerifyOutcomeWire
import com.deepidv.internal.models.reverification.toOutcome
import com.deepidv.internal.models.reverification.toSession
import com.deepidv.internal.services.workflow.requireWorkflowId
import com.deepidv.internal.upload.LivenessFrameUploader
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Typed client for the re-verification endpoints
 * (`create → liveness/start → liveness/upload-url → liveness/complete`).
 *
 * The liveness leg runs the custom provider: challenge script, presigned frame
 * uploads, synchronous `complete`. Every endpoint call routes its error through
 * [remap], which turns the server's business codes into [DeepIDVException.code].
 */
internal class ReVerificationService(
    private val api: ApiClient,
    private val uploader: LivenessFrameUploader,
) : ReVerificationServicing {

    /**
     * `POST /v1/re-verifications` with the default retry policy: a repeat only
     * leaves an orphan `PENDING` row that expires.
     */
    override suspend fun create(workflowId: String, email: String): ReVerificationSession {
        requireWorkflowId(workflowId)
        return remapping {
            api.post<CreateReVerificationBody, ReVerificationSessionWire>(
                path = "/v1/re-verifications",
                body = CreateReVerificationBody(workflowId = workflowId, email = email),
            ).toSession()
        }
    }

    override suspend fun startLiveness(id: String): CustomLivenessSession {
        requireReVerificationId(id)
        return remapping {
            api.post<EmptyBody, ReVerificationStartWire>(
                path = livenessPath(id, "start"),
                body = EmptyBody,
            ).toSession()
        }
    }

    override suspend fun requestUploadUrls(
        id: String,
        frameCount: Int,
        clipMimeType: String?,
    ): LivenessUploadUrls {
        requireReVerificationId(id)
        return remapping {
            api.post<ReVerificationUploadUrlBody, LivenessUploadUrlsWire>(
                path = livenessPath(id, "upload-url"),
                body = ReVerificationUploadUrlBody(frameCount = frameCount, clipMimeType = clipMimeType),
            ).toUrls()
        }
    }

    override suspend fun uploadFrames(
        frames: List<ByteArray>,
        timeline: ByteArray,
        clip: ByteArray?,
        urls: LivenessUploadUrls,
    ) {
        uploader.upload(frames, timeline, clip, urls)
    }

    /**
     * `complete` can take ~25 s server-side (PAD model + face search), so its
     * timeout never drops below [COMPLETE_TIMEOUT_FLOOR]. It is never retried: a
     * retry overlapping a still-running evaluation makes the server score the
     * capture twice. Recovery is the caller's user-initiated retry, which replays
     * a terminal decision.
     */
    override suspend fun completeLiveness(id: String): ReVerifyOutcome {
        requireReVerificationId(id)
        return remapping {
            api.post<EmptyBody, ReVerifyOutcomeWire>(
                path = livenessPath(id, "complete"),
                body = EmptyBody,
                options = RequestOptions(
                    timeout = maxOf(api.config.timeout, COMPLETE_TIMEOUT_FLOOR),
                    maxRetries = 0,
                ),
            ).toOutcome()
        }
    }

    private fun livenessPath(id: String, action: String): String =
        "/v1/re-verifications/${Auth.encodePathSegment(id)}/liveness/$action"

    private inline fun <T> remapping(block: () -> T): T =
        try {
            block()
        } catch (e: DeepIDVException) {
            throw remap(e)
        }

    /**
     * Rebuilds an error whose body is `{"error":"<code>"}` with one of the known
     * re-verification codes: [DeepIDVException.kind], `status` and `rawResponse`
     * are kept, `code` becomes the server string, `message` becomes end-user-safe
     * copy, and a conflict carries the code as its `failureReason`. Anything else
     * is returned untouched.
     */
    private fun remap(error: DeepIDVException): DeepIDVException {
        val text = error.rawResponse?.body?.decodeToString() ?: return error
        val json = runCatching { DeepIDVJson.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: return error
        val code = (json["error"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return error
        val message = MESSAGES[code] ?: return error

        return DeepIDVException(
            kind = error.kind,
            message = message,
            status = error.status,
            code = code,
            rawResponse = error.rawResponse,
            conflict = if (error.kind == DeepIDVException.Kind.CONFLICT) {
                ConflictInfo(failureReason = code)
            } else {
                null
            },
        )
    }

    private companion object {
        val COMPLETE_TIMEOUT_FLOOR = 60.seconds

        /** The business-rule codes the re-verification routes answer with. */
        val MESSAGES = mapOf(
            "not_found" to "Re-verification isn't available here.",
            "reverify_disabled" to "Re-verification isn't enabled for this workflow.",
            "liveness_not_started" to "No liveness check is in progress. Please start again.",
            "liveness_upload_incomplete" to "Your capture didn't finish uploading. Please try again.",
            "expired" to "This re-verification has expired. Please start again.",
            "already_completed" to "This re-verification has already finished.",
            "insufficient_balance" to "Re-verification is temporarily unavailable.",
            "user_not_found" to "No user with this email exists in this organization.",
            "not_previously_verified" to "This user hasn't been verified under this workflow yet.",
        )
    }
}

private fun requireReVerificationId(id: String) {
    if (id.isBlank()) throw DeepIDVException.validation("id must not be blank.")
}
