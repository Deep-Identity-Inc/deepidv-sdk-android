package com.deepidv

import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpTransport
import com.deepidv.internal.http.OkHttpTransport
import com.deepidv.internal.services.DocumentScanService
import com.deepidv.internal.services.FaceLivenessService
import com.deepidv.internal.services.IdentityVerifyService
import com.deepidv.internal.services.liveness.CustomFaceLivenessService
import com.deepidv.internal.services.workflow.WorkflowService
import com.deepidv.internal.services.workflow.steps.completeFaceLiveness
import com.deepidv.internal.services.workflow.steps.startFaceLiveness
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
     * Opens a face liveness session and returns the credentials the on-device
     * detector needs to stream to it.
     *
     * Not part of the supported surface. A session on its own is of no use
     * without the detector that consumes it, so the liveness check is offered as
     * a screen rather than as a headless call, and this exists only because the
     * screen lives in a different Gradle module.
     */
    @InternalDeepIDVApi
    suspend fun createLivenessSession(): LivenessSession = makeFaceLivenessService().createSession()

    /**
     * Reads the verdict for a session opened by [createLivenessSession], waiting
     * for it while the check is still resolving.
     *
     * Not part of the supported surface; see [createLivenessSession].
     */
    @InternalDeepIDVApi
    suspend fun fetchLivenessResult(
        livenessSessionId: String,
        confidenceThreshold: Int? = null,
    ): FaceLivenessResult = makeFaceLivenessService().fetchResult(
        livenessSessionId = livenessSessionId,
        confidenceThreshold = confidenceThreshold,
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
     * Mints the liveness session a workflow's challenge streams against.
     *
     * Not part of the supported surface; see [submitIdVerificationStep].
     */
    @InternalDeepIDVApi
    suspend fun startFaceLivenessStep(sessionId: String): StepSubmissionResult<LivenessStartPayload> =
        makeWorkflowService().startFaceLiveness(sessionId)

    /**
     * Reads back the verdict for a workflow's liveness challenge, waiting for it
     * while the score is still resolving.
     *
     * Not part of the supported surface; see [submitIdVerificationStep].
     */
    @InternalDeepIDVApi
    suspend fun completeFaceLivenessStep(
        sessionId: String,
    ): StepSubmissionResult<LivenessCompletePayload> =
        makeWorkflowService().completeFaceLiveness(sessionId)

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
     * Builds the service behind a workflow's custom liveness step.
     *
     * Not part of the supported surface. It exists only because the liveness
     * screen lives in a different Gradle module.
     */
    @InternalDeepIDVApi
    fun makeCustomFaceLivenessService(): CustomFaceLivenessServicing = CustomFaceLivenessService(
        api = makeApiClient(),
        uploader = LivenessFrameUploader(
            putClient = makePresignedPutClient(),
            clipScope = backgroundScope,
        ),
    )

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

    /** Builds the face liveness service on this client's transport. */
    internal fun makeFaceLivenessService(): FaceLivenessService = FaceLivenessService(
        api = makeApiClient(),
    )

    /** Builds the workflow service on this client's transport. */
    internal fun makeWorkflowService(): WorkflowService = WorkflowService(
        api = makeApiClient(),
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
