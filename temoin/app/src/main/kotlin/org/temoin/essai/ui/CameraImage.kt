package org.temoin.essai.ui

import android.view.Surface
import androidx.camera.viewfinder.compose.Viewfinder
import androidx.camera.viewfinder.core.ViewfinderSurfaceRequest
import androidx.camera.viewfinder.core.camera2.Camera2TransformationInfo
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.awaitCancellation
import org.temoin.capture.CameraInfo

/**
 * L'image de la caméra, entière et sans déformation, téléphone droit ou couché. Le redressement est fait par le
 * composant de Google : l'ancien aperçu étirait l'image (défaut vu en vrai le 24/12/2026).
 */
@Composable
fun CameraImage(camera: CameraInfo, onSurface: (CameraInfo, Surface?) -> Unit) {
    val show by rememberUpdatedState(onSurface)
    val request = remember(camera.id) {
        ViewfinderSurfaceRequest(camera.size.width, camera.size.height, requestId = camera.id)
    }
    val sense = remember(camera.id) { Camera2TransformationInfo.createFromCharacteristics(camera.characteristics) }
    Viewfinder(
        request, Modifier.fillMaxSize(), sense, alignment = Alignment.TopCenter, contentScale = ContentScale.Fit,
    ) {
        onSurfaceSession {
            show(camera, surface)
            try {
                awaitCancellation()
            } finally {
                show(camera, null) // écran éteint ou quitté : la prise continue sans lui
            }
        }
    }
}
