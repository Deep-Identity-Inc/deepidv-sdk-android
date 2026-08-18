package com.deepidv.ui.liveness

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.deepidv.DeepIDVClient
import com.deepidv.ui.components.PlaceholderSurface

/**
 * Runs a face liveness check.
 *
 * A placeholder for now: it renders the themed surface and never calls
 * [onResult]. The liveness session, and the `confidenceThreshold` parameter that
 * goes with it, land with the liveness pipeline.
 *
 * @param client the configured SDK client.
 * @param onResult invoked once when the check finishes or fails.
 */
@Composable
fun FaceLivenessScreen(
    client: DeepIDVClient,
    onResult: (Result<Unit>) -> Unit,
    modifier: Modifier = Modifier,
) {
    PlaceholderSurface(
        title = "Face liveness",
        message = "Liveness capture is coming soon.",
        modifier = modifier,
    )
}
