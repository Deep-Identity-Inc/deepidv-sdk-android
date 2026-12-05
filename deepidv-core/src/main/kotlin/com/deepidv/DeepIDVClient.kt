package com.deepidv

import com.deepidv.classifier.DetectClient
import com.deepidv.classifier.ExtraFrameSlot
import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpTransport
import com.deepidv.internal.http.OkHttpTransport
import com.deepidv.internal.services.DocumentScanService
import com.deepidv.internal.services.IdentityVerifyService
import com.deepidv.internal.services.igaming.BitmapAntiCheatImageCodec
import com.deepidv.internal.services.igaming.IGamingService
import com.deepidv.internal.services.liveness.CustomFaceLivenessService
import com.deepidv.internal.services.liveness.runMovementLiveness
import com.deepidv.internal.services.reverification.ReVerificationService
import com.deepidv.internal.services.workflow.WorkflowService
import com.deepidv.internal.services.workflow.steps.submitIdVerification
import com.deepidv.internal.upload.FileUploader
import com.deepidv.internal.upload.LivenessFrameUploader
import com.deepidv.internal.upload.PresignedPutClient
import com.deepidv.internal.upload.SessionUploader
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay

/**
 * Build with your API key - or a full [DeepIDVConfig] - and hold onto it;
 * it is immutable, takes no `Context`, and is safe to share across coroutines.
 *
 * ```kotlin
 * val client = DeepIDVClient(apiKey = "sk_live_…")
 * ```
 */
class DeepIDVClient internal constructor(
    /** The resolved configuration backing this client, with defaults applied. */
    val config: DeepIDVConfig,
    /**
     * The transport the whole networking stack is built on. Held on the instance
     * so the feature services constructed below share it — and so tests can drive
     * those services against a stub rather than a live socket.
     */
    internal val transport: HttpTransport,
) {

    /**
     * Where best-effort work that must outlive its caller runs, such as the
     * liveness replay clip upload. A supervisor, so one failure never cancels
     * the rest, and owned by the client rather than `GlobalScope`.
     */
    internal val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Creates a client with default configuration and the given API key. */
    constructor(apiKey: String) : this(DeepIDVConfig(apiKey = apiKey))

    /** Creates a client from a fully-specified configuration. */
    constructor(config: DeepIDVConfig) : this(config, OkHttpTransport())

    /**
     * Reads an identity document through server-side OCR.
     *
     * Pass [back] for a card or licence and it is uploaded alongside the front,
     * so its file key comes back on the result — but the reading itself is done
     * from the front alone. Passports have nothing on the reverse worth sending.
     *
     * Leave [type] at its default to let the server infer the document class.
     *
     * @throws DeepIDVException with [DeepIDVException.Kind.VALIDATION] when an
     *   input cannot be read, which is decided before any request is sent.
     */
    suspend fun scanDocument(
        front: FileInput,
        back: FileInput? = null,
        type: DocumentType = DocumentType.AUTO,
    ): DocumentScanResult = makeDocumentScanService().scan(front = front, back = back, type = type)

    /**
     * Checks a selfie against an identity document.
     *
     * Uploads the document (and [documentBack], when given) plus the selfie,
     * then returns the combined document / face-detection / face-match verdict.
     *
     * Confidence values on the result are on a 0–100 scale, unlike
     * [scanDocument], whose confidence is 0–1. Both are reported exactly as the
     * API sends them.
     *
     * @throws DeepIDVException with [DeepIDVException.Kind.VALIDATION] when an
     *   input cannot be read, which is decided before any request is sent.
     */
    suspend fun verifyIdentity(
        documentFront: FileInput,
        documentBack: FileInput? = null,
        selfie: FileInput,
        type: DocumentType = DocumentType.AUTO,
    ): IdentityVerifyResult = makeIdentityVerifyService().verify(
        documentFront = documentFront,
        documentBack = documentBack,
        selfie = selfie,
        type = type,
    )

    /**
     * Opens a workflow session and returns the plan the server drew up for it.
     *
     * A session opened here is headless: no hosted page, no invite email. The
     * plan says which steps this workflow runs, what each of them needs, and
     * which one to start on — hand it to `DeepIDVWorkflowScreen` and it runs
     * itself, or drive it yourself from the state.
     *
     * @param workflowId the workflow to run.
     * @param user the person being verified. Field formats are validated by the
     *   server, so a malformed one comes back as a [DeepIDVException.Kind.VALIDATION].
     * @param expiresInHours how long the session stays usable, 1–8760. Leave it
     *   `null` for the workflow's own default.
     */
    suspend fun createWorkflowSession(
        workflowId: String,
        user: WorkflowUser,
        expiresInHours: Int? = null,
    ): WorkflowSession = makeWorkflowService().createSession(
        workflowId = workflowId,
        user = user,
        expiresInHours = expiresInHours,
    )

    /**
     * Reads where a workflow run currently stands.
     *
     * Read-only and safe to poll. This is the authority on the run: which step is
     * current, how each one went, and how many attempts are left.
     *
     * @throws DeepIDVException with [DeepIDVException.Kind.NOT_FOUND] when there
     *   is no such session, or when the session is not a workflow run.
     */
    suspend fun fetchWorkflowState(sessionId: String): WorkflowExecutionState =
        makeWorkflowService().fetchState(sessionId)

    /**
     * Takes over a session your backend created, and returns the same state a
     * read would.
     *
     * Validates rather than mutates, so it is safely repeatable until the first
     * step is submitted. A session that has already been started comes back as a
     * [DeepIDVException.Kind.CONFLICT] — there is nothing to take over.
     */
    suspend fun startWorkflowSession(sessionId: String): WorkflowExecutionState =
        makeWorkflowService().startRun(sessionId)

    /**
     * Resumes an existing headless session from its current step, returning the
     * execution state the run continues from.
     *
     * Use this to continue a run that ended before the session finished: the
     * applicant cancelled, the app was killed, or a run ended on an error. It
     * works on any non-terminal session, started or not, and the attempt budget
     * is kept.
     *
     * @throws DeepIDVException with [DeepIDVException.Kind.CONFLICT] and
     *   [DeepIDVException.apiCode] [ApiErrorCode.SESSION_TERMINAL] when the
     *   session has already finished; read its outcome with [fetchWorkflowState]
     *   instead.
     */
    suspend fun resumeWorkflowSession(sessionId: String): WorkflowExecutionState =
        makeWorkflowService().resumeRun(sessionId)

    /**
     * Submits an ID-verification step.
     *
     * Not part of the supported surface. Step submission is only meaningful
     * alongside the capture UI that produced the images, so the workflow runner
     * is offered as a screen rather than as a headless call, and this exists only
     * because that screen lives in a different Gradle module.
     */
    @InternalDeepIDVApi
    suspend fun submitIdVerificationStep(
        sessionId: String,
        submission: IdVerificationSubmission,
    ): StepSubmissionResult<EmptyStepPayload> =
        makeWorkflowService().submitIdVerification(sessionId, submission)

    /**
     * Uploads a session's images into their named slots and returns the key the
     * server filed each one under.
     *
     * Not part of the supported surface; see [submitIdVerificationStep].
     */
    @InternalDeepIDVApi
    suspend fun uploadSessionFiles(
        sessionId: String,
        files: Map<SessionUploadSlot, FileInput>,
    ): Map<SessionUploadSlot, String> = makeSessionUploader().upload(sessionId, files)

    /**
     * Uploads the extra frames of the document fronts, each under its own upload
     * type, and returns the key the server filed each one under. The keys go in
     * an ID submission's extra frames, never in its `uploads`.
     *
     * Not part of the supported surface; see [submitIdVerificationStep].
     */
    @InternalDeepIDVApi
    suspend fun uploadExtraFrames(
        sessionId: String,
        files: Map<ExtraFrameSlot, FileInput>,
    ): Map<ExtraFrameSlot, String> = makeSessionUploader().uploadExtraFrames(sessionId, files)

    /**
     * Runs a headless face-movement liveness check on frames you captured, and
     * returns the server's verdict.
     *
     * [sessionId] is an existing session whose `face-liveness` step is configured
     * for the movement challenge. [frames] is the ordered "move closer" sequence,
     * from farthest to closest: at least 3 and at most 8 are sent. More than 8
     * are down-sampled evenly to 8, always keeping the first and the last. Each
     * frame is uploaded as `image/jpeg` exactly as given, without re-encoding, so
     * pass JPEG data. [clip], when given, is an optional `video/mp4` replay that
     * is uploaded on a best-effort basis and never fails the check.
     *
     * [FaceLivenessResult.passed] is decided by the server against the step's
     * own threshold. A face that is not live is a result with `passed == false`,
     * not an error.
     *
     * @throws DeepIDVException with [DeepIDVException.Kind.VALIDATION] when fewer
     *   than 3 frames are given or a frame cannot be read, before any request is
     *   sent, or when the step is configured for the light challenge, which needs
     *   the on-screen flashes of `CustomFaceLivenessScreen` and cannot run headless.
     */
    suspend fun checkMovementLiveness(
        sessionId: String,
        frames: List<FileInput>,
        clip: ByteArray? = null,
    ): FaceLivenessResult = runMovementLiveness(
        sessionId = sessionId,
        frames = frames,
        clip = clip,
        service = makeCustomFaceLivenessService(),
        ioDispatcher = Dispatchers.IO,
    )

    /**
     * Runs the iGaming anti-cheat face check (dedup, self-exclusion,
     * multi-accounting) on [image] against [sessionId], enrolling the face on
     * first sight.
     *
     * The image is sent inline as base64. One too large for the API's 5 MB body
     * limit is downscaled and re-encoded as JPEG to fit; one that already fits is
     * sent byte-identical.
     *
     * The check is fail-soft for bad input, a terminal session or a server error:
     * those answer with a successful [AntiCheatResult.Verdict.Unavailable] /
     * [AntiCheatResult.Action.Allow]. [AntiCheatResult.Action.Block] means the
     * server has already marked the session FAILED.
     *
     * @throws DeepIDVException with [DeepIDVException.Kind.CONFLICT] and
     *   [DeepIDVException.apiCode] [ApiErrorCode.STEP_NOT_CONFIGURED] when the
     *   session has no workflow or its workflow has no `anti-cheat` step. This is
     *   the backend's real behaviour; the iOS SDK documents a 200 `UNAVAILABLE`
     *   answer instead, which the server no longer sends.
     * @throws DeepIDVException with [DeepIDVException.Kind.NOT_FOUND] when the
     *   session does not exist or belongs to another organisation.
     * @throws DeepIDVException with [DeepIDVException.Kind.VALIDATION], before any
     *   request is sent, when [sessionId] is blank, the image cannot be read, or
     *   it is too large and cannot be decoded or shrunk enough.
     */
    suspend fun checkAntiCheat(
        sessionId: String,
        image: FileInput,
        deviceFingerprint: String? = null,
    ): AntiCheatResult = makeIGamingService().checkAntiCheat(sessionId, image, deviceFingerprint)

    /**
     * Checks whether [ipAddress] is a VPN, proxy, Tor or datacenter address,
     * against the session's `vpn-detection` workflow step. The SDK cannot know
     * the device's public IP, so the caller supplies it.
     *
     * @throws DeepIDVException with [DeepIDVException.Kind.CONFLICT] and
     *   [DeepIDVException.apiCode] [ApiErrorCode.STEP_NOT_CONFIGURED] when the
     *   session's workflow has no `vpn-detection` step. This is the backend's
     *   real behaviour; the iOS SDK documents a 200 `UNAVAILABLE` answer instead,
     *   which the server no longer sends.
     * @throws DeepIDVException with [DeepIDVException.Kind.NOT_FOUND] when the
     *   session does not exist.
     */
    suspend fun checkVPN(sessionId: String, ipAddress: String): IPCheckResult =
        makeIGamingService().checkVPN(sessionId, ipAddress)

    /**
     * Resolves [ipAddress] to a jurisdiction and checks it against the session's
     * `ip-jurisdiction` workflow step. Same contract as [checkVPN].
     *
     * @throws DeepIDVException with [DeepIDVException.Kind.CONFLICT] and
     *   [DeepIDVException.apiCode] [ApiErrorCode.STEP_NOT_CONFIGURED] when the
     *   session's workflow has no `ip-jurisdiction` step. This is the backend's
     *   real behaviour; the iOS SDK documents a 200 `UNAVAILABLE` answer instead,
     *   which the server no longer sends.
     * @throws DeepIDVException with [DeepIDVException.Kind.NOT_FOUND] when the
     *   session does not exist.
     */
    suspend fun checkIPJurisdiction(sessionId: String, ipAddress: String): IPCheckResult =
        makeIGamingService().checkIPJurisdiction(sessionId, ipAddress)

    /**
     * Builds the service behind a workflow's custom liveness step.
     *
     * Not part of the supported surface. It exists only because the liveness
     * screen lives in a different Gradle module.
     */
    @InternalDeepIDVApi
    fun makeCustomFaceLivenessService(): CustomFaceLivenessServicing = CustomFaceLivenessService(
        api = makeApiClient(),
        uploader = makeLivenessFrameUploader(),
    )

    /**
     * Builds the service behind re-verification.
     *
     * Not part of the supported surface. It exists only because the re-verify
     * screen lives in a different Gradle module.
     */
    @InternalDeepIDVApi
    fun makeReVerificationService(): ReVerificationServicing = ReVerificationService(
        api = makeApiClient(),
        uploader = makeLivenessFrameUploader(),
    )

    /**
     * Builds the liveness frame/timeline/clip uploader shared by custom liveness
     * and re-verification: presigned PUTs on this client's transport, with the
     * best-effort clip launched on the client-owned background scope.
     */
    internal fun makeLivenessFrameUploader(): LivenessFrameUploader = LivenessFrameUploader(
        putClient = makePresignedPutClient(),
        clipScope = backgroundScope,
    )

    /**
     * Builds the client that sends capture frames to [sessionId]'s document
     * classifier.
     *
     * Not part of the supported surface. It exists only because the capture
     * screen lives in a different Gradle module.
     *
     * @throws DeepIDVException with [DeepIDVException.Kind.VALIDATION] when
     *   [sessionId] is blank.
     */
    @InternalDeepIDVApi
    fun makeDetectClient(sessionId: String): DetectClient =
        DetectClient(api = makeApiClient(), sessionId = sessionId)

    /** Builds an API client bound to this client's config and transport. */
    internal fun makeApiClient(): ApiClient = ApiClient(config = config, transport = transport)

    /** Builds a file uploader bound to this client's config and transport. */
    internal fun makeFileUploader(): FileUploader = FileUploader(
        config = config,
        apiClient = makeApiClient(),
        transport = transport,
    )

    /** Builds the document scan service on this client's transport. */
    internal fun makeDocumentScanService(): DocumentScanService = DocumentScanService(
        api = makeApiClient(),
        uploader = makeFileUploader(),
    )

    /** Builds the identity verify service on this client's transport. */
    internal fun makeIdentityVerifyService(): IdentityVerifyService = IdentityVerifyService(
        api = makeApiClient(),
        uploader = makeFileUploader(),
    )

    /** Builds the workflow service on this client's transport. */
    internal fun makeWorkflowService(): WorkflowService = WorkflowService(
        api = makeApiClient(),
    )

    /** Builds the iGaming service on this client's transport. */
    internal fun makeIGamingService(): IGamingService = IGamingService(
        api = makeApiClient(),
        codec = BitmapAntiCheatImageCodec,
        workDispatcher = Dispatchers.Default,
    )

    /** Builds the session uploader on this client's transport. */
    internal fun makeSessionUploader(): SessionUploader = SessionUploader(
        api = makeApiClient(),
        putClient = makePresignedPutClient(),
    )

    /** Builds the client for presigned S3 PUTs on this client's transport. */
    internal fun makePresignedPutClient(): PresignedPutClient = PresignedPutClient(
        config = config,
        transport = transport,
        sleeper = { delay(it) },
        jitter = { Random.Default.nextDouble() },
    )
}
