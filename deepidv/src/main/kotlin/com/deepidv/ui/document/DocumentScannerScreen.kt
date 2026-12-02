package com.deepidv.ui.document

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.deepidv.DeepIDVClient
import com.deepidv.DocumentScanResult
import com.deepidv.DocumentType
import com.deepidv.ui.components.DeepIDVScreenRoot

/**
 * Captures an identity document and runs it through server-side OCR.
 *
 * Opens with a short advice carousel, then guides the person through capture —
 * one side for a passport, front and back for a card or licence — and returns
 * what the OCR read.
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
 * @param onResult invoked once when the scan finishes, fails or is cancelled.
 */
@Composable
fun DocumentScannerScreen(
    client: DeepIDVClient,
    documentType: DocumentType,
    onResult: (Result<DocumentScanResult>) -> Unit,
    modifier: Modifier = Modifier,
) {
    DeepIDVScreenRoot(language = client.config.language) {
        DocumentCaptureFlow(
            documentType = documentType,
            complete = { front, back, type -> client.scanDocument(front, back, type) },
            onResult = onResult,
            modifier = modifier,
        )
    }
}
