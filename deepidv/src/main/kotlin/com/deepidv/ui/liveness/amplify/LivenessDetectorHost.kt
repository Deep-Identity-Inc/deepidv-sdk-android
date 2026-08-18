@file:OptIn(InternalDeepIDVApi::class)

package com.deepidv.ui.liveness.amplify

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.amplifyframework.core.Action
import com.amplifyframework.core.Consumer
import com.amplifyframework.ui.liveness.ui.FaceLivenessDetector
import com.amplifyframework.ui.liveness.ui.LivenessColorScheme
import com.deepidv.DeepIDVException
import com.deepidv.InternalDeepIDVApi
import com.deepidv.LivenessSession
import com.deepidv.ui.theme.DeepIDVTheme

/**
 * The one place the SDK composes AWS's liveness detector.
 *
 * Everything Amplify-shaped stops here: the session becomes a session id, a
 * region and a credentials provider, and what comes back out is a plain
 * completion or one of the SDK's own errors. Nothing above this file imports
 * Amplify, and nothing below it knows the SDK exists.
 *
 * The completion carries no verdict, and that is not an omission — the score is
 * only ever the server's to give, so it is read back over HTTP afterwards.
 */
@Composable
internal fun LivenessDetectorHost(
    session: LivenessSession,
    onComplete: () -> Unit,
    onError: (DeepIDVException) -> Unit,
) {
    val latestOnComplete by rememberUpdatedState(onComplete)
    val latestOnError by rememberUpdatedState(onError)

    // The detector's screens read the ambient Material colour scheme, so without
    // a theme around them they would come out in Material's own default palette.
    // This is the only Material in the SDK, and it goes no further than the
    // detector it exists for.
    MaterialTheme(
        colorScheme = LivenessColorScheme.default().copy(
            primary = DeepIDVTheme.colors.primary,
            error = DeepIDVTheme.colors.error,
        ),
    ) {
        FaceLivenessDetector(
            sessionId = session.livenessSessionId,
            region = session.region,
            credentialsProvider = LivenessCredentialsProvider(session.credentials),
            // AWS's own warm-up screen, kept as it ships.
            disableStartView = false,
            onComplete = Action { latestOnComplete() },
            onError = Consumer { error -> latestOnError(FaceLivenessErrorMapper.map(error)) },
        )
    }
}
