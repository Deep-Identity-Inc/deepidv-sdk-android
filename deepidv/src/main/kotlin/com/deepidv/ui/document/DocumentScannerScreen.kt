package com.deepidv.ui.document

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.deepidv.DeepIDVClient
import com.deepidv.DocumentCamera
import com.deepidv.DocumentScanResult
import com.deepidv.DocumentType
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.workflow.resolveDocumentCamera

/**
 * Captures an identity document and runs it through server-side OCR.
 *
 * Guides the person through capture — one side for a passport, front and back
 * for a card or licence — with auto-capture and a manual-shutter fallback, and
 * returns what the OCR read.
 *
 * The camera is the one in [com.deepidv.DeepIDVConfig.documentCamera] — the
 * front camera by default — unless [documentCamera] overrides it; when the
 * device lacks that camera the other one opens. The framing-tips intro comes
 * first only when [com.deepidv.DeepIDVConfig.showsDocumentCaptureIntro] is set
 * (off by default: the camera opens straight away). This screen never uses the
 * document classifier; capture runs on the on-device checks alone.
 *
 * [onResult] fires exactly once per instance of this screen: on success, on
 * failure, or with a cancellation when the person backs out. It does not fire if
 * the host simply navigates away.
 *
 * The host must declare `android.permission.CAMERA` in its manifest. This screen
 * asks for it; a refusal comes back as a
 * [com.deepidv.DeepIDVException.Kind.CAMERA_PERMISSION_DENIED] failure, and the
 * screen offers a way into system settings.
 *
 * @param client the configured SDK client.
 * @param documentType which document is being scanned. Decides whether one side
 *   or two are collected.
 * @param documentCamera the camera for the document photos, over the config's;
 *   `null` (the default) keeps the config's.
 * @param onResult invoked once when the scan finishes, fails or is cancelled.
 */
// The parameters follow iOS's DocumentScannerView (documentCamera before
// onResult), with the modifier last, so the optional modifier comes after it.
@Suppress("ModifierParameter")
@Composable
fun DocumentScannerScreen(
    client: DeepIDVClient,
    documentType: DocumentType,
    documentCamera: DocumentCamera? = null,
    onResult: (Result<DocumentScanResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    DeepIDVScreenRoot(language = client.config.language) {
        DocumentCaptureFlow(
            documentType = documentType,
            documentCamera = resolveDocumentCamera(documentCamera, client.config.documentCamera),
            complete = { front, back, type -> client.scanDocument(front, back, type) },
            onResult = onResult,
            modifier = modifier,
            showsIntro = client.config.showsDocumentCaptureIntro,
        )
    }
}
