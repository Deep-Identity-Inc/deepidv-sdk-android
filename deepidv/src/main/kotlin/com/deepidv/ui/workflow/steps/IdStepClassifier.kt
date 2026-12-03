@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.workflow.steps

import android.util.Log
import com.deepidv.DeepIDVClient
import com.deepidv.DocumentType
import com.deepidv.InternalDeepIDVApi
import com.deepidv.classifier.DetectClient
import com.deepidv.ui.capture.MonotonicSeconds
import com.deepidv.ui.capture.document.classifier.ClassifierAvailability
import com.deepidv.ui.capture.document.classifier.CodecClassifierImaging
import com.deepidv.ui.capture.document.classifier.DetectSending
import com.deepidv.ui.capture.document.classifier.DocumentClassifierScanner
import com.deepidv.ui.capture.document.classifier.DocumentClassifying
import com.deepidv.ui.capture.image.AndroidImageCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

private const val LOG_TAG = "DeepIDV"

/**
 * The document classifier for one ID step: whether it works in this session
 * ([availability], shared by every capture of the step and the step's
 * submission) and how to build one for a capture ([make]). The port of iOS
 * `IDVerificationStepFlowModel.ClassifierSetup` with its `usesClassifierRules`
 * and `classifier(for:)`.
 *
 * Confined to the main thread, like the capture models that use it.
 *
 * **A classifier that cannot be built** turns the rules off for the rest of the
 * step, as the session's classifier being unavailable does on iOS (the rules
 * follow `availability.state != .unavailable`, IDVerificationStepFlowModel.swift
 * 246-248): with no classifier there is nothing to stand in for the on-device
 * blur gate. The capture that hit the failure keeps the rules it was asked with
 * (it runs steady-only, as one whose classifier 403s mid-scan does); every later
 * capture of the step gets no classifier and the on-device checks. The failure
 * is the device's, not the server's, so [availability] is left alone: a server
 * that already answered still gets the fields of the fronts it confirmed.
 */
internal class IdStepClassifier(
    val availability: ClassifierAvailability,
    private val make: (DocumentType, ClassifierAvailability, CoroutineScope) -> DocumentClassifying,
) {
    private var cannotBuild = false

    /**
     * Whether captures follow the classifier's rules (blur never holds a frame
     * back; a back or a passport page is taken once steady): while the session's
     * classifier is not known to be unavailable and one can be built.
     */
    val usesClassifierRules: Boolean
        get() = !cannotBuild && availability.state != ClassifierAvailability.State.UNAVAILABLE

    /**
     * A classifier for the front or passport page of [type], confined to
     * [scope]; `null` once the session's classifier is unavailable or one could
     * not be built. Passports get one too.
     */
    fun classifierFor(type: DocumentType, scope: CoroutineScope): DocumentClassifying? {
        if (!usesClassifierRules) return null
        return try {
            make(type, availability, scope)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Document classifier could not be built; capturing on-device only.", e)
            cannotBuild = true
            null
        }
    }
}

/**
 * The session's document classifier for an ID step, or `null` when the client
 * has it turned off (`DeepIDVConfig.usesDocumentClassifier`) or its detect
 * client cannot be built (a blank session id): the step then captures on the
 * on-device checks alone and sends no classifier fields.
 *
 * Extra frames of each card front go with the submission: a server that answers
 * the classifier accepts them too (they shipped together).
 */
internal fun idStepClassifier(client: DeepIDVClient, sessionId: String): IdStepClassifier? {
    if (!client.config.usesDocumentClassifier) return null
    // Built once, inside error handling: the detect client refuses a blank
    // session id at construction. It holds no per-scan state, so every
    // scanner of the step shares it.
    val detectClient: DetectClient = try {
        client.makeDetectClient(sessionId)
    } catch (e: Exception) {
        Log.w(LOG_TAG, "Document classifier refused this session id; capturing on-device only.", e)
        return null
    }
    return IdStepClassifier(ClassifierAvailability(sendsExtraFrames = true)) { type, availability, scope ->
        DocumentClassifierScanner(
            documentType = type,
            sessionId = sessionId,
            detector = DetectSending(detectClient::detect),
            imaging = CodecClassifierImaging(AndroidImageCodec()),
            availability = availability,
            scope = scope,
            // Frame crops and encodes run off the UI thread; the scanner itself
            // stays confined to the capture's scope.
            workContext = Dispatchers.Default,
            // The capture model's clock: it passes its `now` to the scanner.
            clock = MonotonicSeconds,
        )
    }
}
