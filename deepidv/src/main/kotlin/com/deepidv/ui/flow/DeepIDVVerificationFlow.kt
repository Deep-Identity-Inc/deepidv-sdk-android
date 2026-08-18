package com.deepidv.ui.flow

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.deepidv.DeepIDVClient
import com.deepidv.ui.components.PlaceholderSurface

/**
 * The drop-in guided verification flow: one composable that runs a host through
 * every step and reports the outcome once.
 *
 * Today it renders a themed placeholder and never calls [onResult] — the step
 * pipeline it orchestrates does not exist yet. The signature is here so hosts
 * can wire up navigation and see the SDK on screen before then.
 *
 * `Result<Unit>` is a stand-in for the real verification result, which arrives
 * with the flow itself. That change is breaking by design, ahead of 1.0.
 *
 * @param client the configured SDK client.
 * @param onResult invoked once when the flow finishes or fails.
 */
@Composable
fun DeepIDVVerificationFlow(
    client: DeepIDVClient,
    onResult: (Result<Unit>) -> Unit,
    modifier: Modifier = Modifier,
) {
    PlaceholderSurface(
        title = "Identity verification",
        message = "The guided verification flow is coming soon.",
        modifier = modifier,
    )
}
