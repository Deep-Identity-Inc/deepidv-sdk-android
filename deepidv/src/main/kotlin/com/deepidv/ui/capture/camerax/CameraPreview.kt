package com.deepidv.ui.capture.camerax

import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * The camera's live preview.
 *
 * A view rather than a composable because that is what CameraX draws into.
 * Compatible mode is chosen over performance mode so the preview composites
 * normally with the overlay drawn on top of it — a surface view would punch a
 * hole through the scrim.
 */
@Composable
internal fun CameraPreview(controller: CameraXController, modifier: Modifier = Modifier) {
    CameraPreview(onAttach = controller::attach, modifier = modifier)
}

/**
 * The live preview for any controller: [onAttach] receives the view once it is
 * created, so the face camera can share this without a common controller type.
 */
@Composable
internal fun CameraPreview(onAttach: (PreviewView) -> Unit, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            PreviewView(context).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                onAttach(this)
            }
        },
    )
}
