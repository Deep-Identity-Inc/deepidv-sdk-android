package com.deepidv.ui.deepfake

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.deepidv.DeepIDVClient
import com.deepidv.R
import com.deepidv.ui.components.DeepIDVScreenRoot
import com.deepidv.ui.components.PlaceholderSurface

/**
 * Screens a captured face for signs of a deepfake.
 *
 * A placeholder for now: it renders the themed surface and never calls
 * [onResult].
 *
 * @param client the configured SDK client.
 * @param onResult invoked once when the check finishes or fails.
 */
@Composable
internal fun DeepfakeDetectionScreen(
    client: DeepIDVClient,
    onResult: (Result<Unit>) -> Unit,
    modifier: Modifier = Modifier,
) {
    DeepIDVScreenRoot(language = client.config.language) {
        PlaceholderSurface(
            title = stringResource(R.string.deepidv_deepfake_detection),
            message = stringResource(R.string.deepidv_coming_soon),
            modifier = modifier,
        )
    }
}
