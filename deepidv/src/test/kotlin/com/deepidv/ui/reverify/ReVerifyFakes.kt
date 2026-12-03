package com.deepidv.ui.reverify

import com.deepidv.ChallengeScript
import com.deepidv.ChallengeStep
import com.deepidv.ChallengeType
import com.deepidv.CustomLivenessSession
import com.deepidv.FaceLivenessResult
import com.deepidv.LivenessUploadUrls
import com.deepidv.ReVerificationServicing
import com.deepidv.ReVerificationSession
import com.deepidv.ReVerifyAttempts
import com.deepidv.ReVerifyDecision
import com.deepidv.ReVerifyOutcome
import com.deepidv.ui.capture.permission.CameraAuthorizationStatus
import com.deepidv.ui.capture.permission.CameraAuthorizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

internal val reVerifyScript = ChallengeScript(
    ChallengeType.FACE_MOVEMENT,
    2000,
    listOf(ChallengeStep("move-closer", 0)),
)

internal val verifiedOutcome = ReVerifyOutcome(
    decision = ReVerifyDecision.VERIFIED,
    attempts = ReVerifyAttempts(failed = 0, max = 3),
    livenessStatus = FaceLivenessResult.Status.SUCCEEDED,
    livenessConfidence = 92.0,
    userId = "user-1",
    originalSessionId = "sess-original",
)

/** A non-verified decision with the given counters (iOS `outcome(_:failed:max:)`). */
internal fun outcome(decision: ReVerifyDecision, failed: Int, max: Int = 3) = ReVerifyOutcome(
    decision = decision,
    attempts = ReVerifyAttempts(failed = failed, max = max),
    livenessStatus = if (decision == ReVerifyDecision.RETRY_LIVENESS) {
        FaceLivenessResult.Status.FAILED
    } else {
        FaceLivenessResult.Status.SUCCEEDED
    },
    livenessConfidence = 80.0,
)

/**
 * The scripted [ReVerificationServicing] (iOS `FakeReVerify`). Records every
 * call, answers [Operation]'s n-th call with a scripted error via [fail],
 * suspends an operation on a gate via [hang] (recording a cancelled wait in
 * [cancelledCalls]), and answers `complete` from [outcomes] in order, then
 * [verifiedOutcome].
 */
internal class FakeReVerificationService : ReVerificationServicing {

    enum class Operation { CREATE, START, UPLOAD_URL, UPLOAD, COMPLETE }

    data class CreateCall(val workflowId: String, val email: String)

    data class UploadUrlCall(val reVerificationId: String, val frameCount: Int, val clipMimeType: String?)

    /** One `uploadFrames` call, as received. The byte arrays compare by content in [sameAs]. */
    class UploadCall(
        val frames: List<ByteArray>,
        val timeline: ByteArray,
        val clip: ByteArray?,
        val urls: LivenessUploadUrls,
    ) {
        fun sameAs(other: UploadCall): Boolean =
            frames.size == other.frames.size &&
                frames.indices.all { frames[it].contentEquals(other.frames[it]) } &&
                timeline.contentEquals(other.timeline) &&
                clip.contentEquals(other.clip) &&
                urls == other.urls
    }

    val outcomes = ArrayDeque<ReVerifyOutcome>()

    private val errors = mutableMapOf<Operation, MutableMap<Int, Throwable>>()
    private val gates = mutableMapOf<Operation, Pair<Int, CompletableDeferred<Unit>>>()

    val createCalls = mutableListOf<CreateCall>()
    val startCalls = mutableListOf<String>()
    val uploadUrlCalls = mutableListOf<UploadUrlCall>()
    val uploadCalls = mutableListOf<UploadCall>()
    val completeCalls = mutableListOf<String>()

    /** Every hung call that was cancelled while it waited on its gate. */
    val cancelledCalls = mutableListOf<Operation>()

    /** Makes the [call]-th call of [operation] throw [error]. */
    fun fail(operation: Operation, error: Throwable, call: Int = 1) {
        errors.getOrPut(operation) { mutableMapOf() }[call] = error
    }

    /**
     * Suspends every call of [operation] from the [fromCall]-th on until the
     * returned gate completes (or the caller is cancelled).
     */
    fun hang(operation: Operation, fromCall: Int = 1): CompletableDeferred<Unit> =
        CompletableDeferred<Unit>().also { gates[operation] = fromCall to it }

    override suspend fun create(workflowId: String, email: String): ReVerificationSession {
        createCalls += CreateCall(workflowId, email)
        answer(Operation.CREATE, createCalls.size)
        return ReVerificationSession(
            reVerificationId = "rv-1",
            workflowId = workflowId,
            status = "PENDING",
            expiresAt = "2026-09-24T12:15:00.000Z",
            livenessChallengeType = ChallengeType.FACE_MOVEMENT,
        )
    }

    override suspend fun startLiveness(id: String): CustomLivenessSession {
        startCalls += id
        answer(Operation.START, startCalls.size)
        return CustomLivenessSession("lv-${startCalls.size}", reVerifyScript)
    }

    override suspend fun requestUploadUrls(id: String, frameCount: Int, clipMimeType: String?): LivenessUploadUrls {
        uploadUrlCalls += UploadUrlCall(id, frameCount, clipMimeType)
        answer(Operation.UPLOAD_URL, uploadUrlCalls.size)
        // Distinct per call, so a test can tell which minting a PUT used.
        val mint = uploadUrlCalls.size
        return LivenessUploadUrls(
            frameUploadUrls = List(frameCount) { "https://s3.test/$mint/frame_$it.jpg" },
            frameKeys = List(frameCount) { "frame_$it.jpg" },
            timelineUploadUrl = "https://s3.test/$mint/timeline.json",
            timelineKey = "timeline.json",
            clipUploadUrl = clipMimeType?.let { "https://s3.test/$mint/clip.mp4" },
            clipKey = clipMimeType?.let { "clip.mp4" },
        )
    }

    override suspend fun uploadFrames(
        frames: List<ByteArray>,
        timeline: ByteArray,
        clip: ByteArray?,
        urls: LivenessUploadUrls,
    ) {
        uploadCalls += UploadCall(frames, timeline, clip, urls)
        answer(Operation.UPLOAD, uploadCalls.size)
    }

    override suspend fun completeLiveness(id: String): ReVerifyOutcome {
        completeCalls += id
        answer(Operation.COMPLETE, completeCalls.size)
        return outcomes.removeFirstOrNull() ?: verifiedOutcome
    }

    private suspend fun answer(operation: Operation, call: Int) {
        gates[operation]?.let { (fromCall, gate) ->
            if (call >= fromCall) {
                try {
                    gate.await()
                } catch (e: CancellationException) {
                    cancelledCalls += operation
                    throw e
                }
            }
        }
        errors[operation]?.get(call)?.let { throw it }
    }
}

/** A camera authorizer a test can change between calls (iOS `TestCamera`). */
internal class TestCamera(
    var status: CameraAuthorizationStatus,
    var grantsOnRequest: Boolean = true,
) : CameraAuthorizer {

    /** How many times the prompt was raised. */
    var requestCount: Int = 0
        private set

    override fun status(): CameraAuthorizationStatus = status

    override suspend fun request(): Boolean {
        requestCount++
        return grantsOnRequest
    }
}
