package org.temoin.essai.ui

import android.view.Surface
import androidx.camera.viewfinder.compose.Viewfinder
import androidx.camera.viewfinder.core.TransformationInfo
import androidx.camera.viewfinder.core.ViewfinderSurfaceRequest
import androidx.camera.viewfinder.core.camera2.Camera2TransformationInfo
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.awaitCancellation
import org.temoin.capture.CameraInfo
import org.temoin.capture.Facing
import org.temoin.capture.Rotation

/**
 * L'image de la caméra, entière et sans déformation, téléphone droit ou couché. Le redressement est fait par le
 * composant de Google : l'ancien aperçu étirait l'image (défaut vu en vrai le 24/12/2026).
 */
@Composable
fun CameraImage(camera: CameraInfo, onSurface: (CameraInfo, Surface) -> Unit, onGone: (Surface) -> Unit) {
    val show by rememberUpdatedState(onSurface)
    val hide by rememberUpdatedState(onGone)
    val request = remember(camera.id) {
        ViewfinderSurfaceRequest(camera.size.width, camera.size.height, requestId = camera.id)
    }
    // Le composant attend le sens de l'image par rapport à l'écran, et sa propre fonction ne donne que le montage du
    // capteur : sans ce calcul, l'aperçu est écrasé téléphone couché.
    val turns = key(LocalConfiguration.current) { LocalView.current.display?.rotation ?: 0 }
    val sense = remember(camera.id, turns) {
        val base = Camera2TransformationInfo.createFromCharacteristics(camera.characteristics)
        TransformationInfo(
            Rotation.forScreen(camera.sensor, turns, camera.facing == Facing.FRONT),
            base.isSourceMirroredHorizontally, base.isSourceMirroredVertically,
        )
    }
    Viewfinder(
        request, Modifier.fillMaxSize(), sense, alignment = Alignment.TopCenter, contentScale = ContentScale.Fit,
    ) {
        onSurfaceSession {
            show(camera, surface)
            try {
                awaitCancellation()
            } finally {
                hide(surface) // la prise continue sans l'écran
            }
        }
    }
}
