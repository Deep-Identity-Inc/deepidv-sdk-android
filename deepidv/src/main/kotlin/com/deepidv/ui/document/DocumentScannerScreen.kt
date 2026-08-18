package com.deepidv.ui.document

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.deepidv.DeepIDVClient
import com.deepidv.ui.components.PlaceholderSurface

/**
 * Captures an identity document and runs it through server-side OCR.
 *
 * A placeholder for now: it renders the themed surface and never calls
 * [onResult]. The camera pipeline, and the `documentType` parameter that goes
 * with it, land alongside the document types themselves.
 *
 * @param client the configured SDK client.
 * @param onResult invoked once when the scan finishes or fails.
 */
@Composable
fun DocumentScannerScreen(
    client: DeepIDVClient,
    onResult: (Result<Unit>) -> Unit,
    modifier: Modifier = Modifier,
) {
    PlaceholderSurface(
        title = "Document scanner",
        message = "Document capture is coming soon.",
        modifier = modifier,
    )
}
