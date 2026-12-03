package com.deepidv.ui.workflow.steps

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.deepidv.CaptureMode
import com.deepidv.DocumentCamera
import com.deepidv.DocumentType
import com.deepidv.FileInput
import com.deepidv.ui.document.DocumentCaptureFlow
import com.deepidv.ui.selfie.SelfieCaptureScreen

/** What a document capture is asked to photograph, and how. */
internal data class DocumentCaptureRequest(
    val documentType: DocumentType,
    /** The sides to collect; `null` takes the document type's own default. */
    val captureMode: CaptureMode?,
    val camera: DocumentCamera,
    /** Whether the framing-tips intro comes before the camera. */
    val showsIntro: Boolean,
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
 * Today's capture screens.
 *
 * The document surface does not yet take a camera or an intro switch, and has no
 * classifier, so it ignores [DocumentCaptureRequest.camera] and
 * [DocumentCaptureRequest.showsIntro] and never calls `onFrontCaptured` — the
 * step submits without classifier fields until the scanner that has them lands.
 */
internal object DefaultCaptureSurfaces : CaptureSurfaces {

    @Composable
    override fun Document(
        request: DocumentCaptureRequest,
        onFrontCaptured: (FrontCaptureReport) -> Unit,
        onResult: (Result<CapturedDocument>) -> Unit,
        modifier: Modifier,
    ) {
        DocumentCaptureFlow(
            documentType = request.documentType,
            // Capture only: the images are carried forward as they are, and the
            // step submission is what the server reads them from.
            complete = { front, back, _ -> CapturedDocument(front, back) },
            onResult = onResult,
            modifier = modifier,
            captureMode = request.captureMode,
        )
    }

    @Composable
    override fun Selfie(faceFrontPhotoOnly: Boolean, onResult: (Result<FileInput>) -> Unit, modifier: Modifier) {
        SelfieCaptureScreen(onResult = onResult, modifier = modifier)
    }
}
