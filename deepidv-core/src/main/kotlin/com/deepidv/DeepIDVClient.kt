package com.deepidv

import com.deepidv.internal.http.ApiClient
import com.deepidv.internal.http.HttpTransport
import com.deepidv.internal.http.OkHttpTransport
import com.deepidv.internal.services.DocumentScanService
import com.deepidv.internal.services.FaceLivenessService
import com.deepidv.internal.services.IdentityVerifyService
import com.deepidv.internal.upload.FileUploader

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
}
