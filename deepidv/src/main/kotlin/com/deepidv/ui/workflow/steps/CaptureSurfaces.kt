package com.deepidv.ui.workflow.steps

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import com.deepidv.CaptureMode
import com.deepidv.DocumentCamera
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.ui.capture.document.classifier.DocumentClassifying
import com.deepidv.ui.document.DocumentCaptureFlow
import com.deepidv.ui.document.documentFlowArguments
import com.deepidv.ui.selfie.SelfieCaptureFlow
import kotlinx.coroutines.CoroutineScope

/** What a document capture is asked to photograph, and how. */
internal data class DocumentCaptureRequest(
    val documentType: DocumentType,
    /** The sides to collect; `null` takes the document type's own default. */
    val captureMode: CaptureMode?,
    val camera: DocumentCamera,
    /** Whether the framing-tips intro comes before the camera. */
    val showsIntro: Boolean,
    /**
     * Builds the document classifier for this capture, in the scope the capture
     * runs in; `null` (or a `null` answer) captures with the on-device checks only.
     */
    val classifier: ((CoroutineScope) -> DocumentClassifying?)? = null,
    /** The session captures by the classifier's rules (ID capture v2). */
    val usesClassifierRules: Boolean = false,
)

/** A photographed document: its front, and its back when one was asked for. */
internal data class CapturedDocument(val front: FileInput, val back: FileInput?)

/**
 * The camera screens a workflow step captures with.
 *
 * Behind an interface so the document surface can be replaced wholesale (the
 * classifier-aware scanner) without the step flows that use it changing.
 */
internal interface CaptureSurfaces {

    /**
     * Photographs the document in [request]. [onFrontCaptured] reports what was
     * learnt about the front before the capture completes; [onResult] fires once
     * with the images, or with the failure or cancellation.
     */
    @Composable
    fun Document(
        request: DocumentCaptureRequest,
        onFrontCaptured: (FrontCaptureReport) -> Unit,
        onResult: (Result<CapturedDocument>) -> Unit,
        modifier: Modifier,
    )

    /** Takes the selfie; [onResult] fires once. */
    @Composable
    fun Selfie(faceFrontPhotoOnly: Boolean, onResult: (Result<FileInput>) -> Unit, modifier: Modifier)
}

/**
 * The SDK's own capture screens. The document surface honours the request's
 * camera, intro switch and classifier, and reports every front through
 * `onFrontCaptured` (with an empty report when there is no classifier).
 */
internal object DefaultCaptureSurfaces : CaptureSurfaces {

    @Composable
    override fun Document(
        request: DocumentCaptureRequest,
        onFrontCaptured: (FrontCaptureReport) -> Unit,
        onResult: (Result<CapturedDocument>) -> Unit,
        modifier: Modifier,
    ) {
        val args = documentFlowArguments(request)
        // The capture is built once for a document, its sides and a camera: a
        // new one of any starts a new capture rather than being ignored.
        key(request.documentType, request.captureMode, args.camera) {
            DocumentCaptureFlow(
                documentType = request.documentType,
                documentCamera = args.camera,
                // Capture only: the images are carried forward as they are, and the
                // step submission is what the server reads them from.
                complete = { front, back, _ -> CapturedDocument(front, back) },
                onResult = onResult,
                modifier = modifier,
                captureMode = request.captureMode,
                showsIntro = args.showsIntro,
                classifier = args.classifier,
                onFrontCaptured = onFrontCaptured,
            )
        }
    }

    @Composable
    override fun Selfie(faceFrontPhotoOnly: Boolean, onResult: (Result<FileInput>) -> Unit, modifier: Modifier) {
        SelfieCaptureFlow(onResult, modifier, faceFrontPhotoOnly)
    }
}
