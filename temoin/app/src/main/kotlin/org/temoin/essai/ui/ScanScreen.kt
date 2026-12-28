package org.temoin.essai.ui

import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.temoin.PairingCode
import org.temoin.contrat.Journal
import org.temoin.essai.R
import java.util.concurrent.Executors

/** Relier l'ordinateur en visant le carré qu'il affiche. [camera] : l'image, et ce qui y est vu. */
@Composable
fun ScanScreen(
    onBack: () -> Unit, onCode: (PairingCode) -> Unit, camera: @Composable BoxScope.((Seen) -> Unit) -> Unit,
) = Column(Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding()) {
    var wrong by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    ScreenTitle(stringResource(R.string.computer_link), onBack)
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.scan_text), fontSize = 18.sp, lineHeight = 24.sp)
        if (wrong) Text(stringResource(R.string.scan_wrong), color = Colors.Wait, fontSize = 17.sp)
    }
    Box(
        Modifier.weight(1f).fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(22.dp)).background(Colors.Panel),
        Alignment.Center,
    ) {
        camera { seen ->
            if (seen is Seen.Code && !done) {
                done = true
                onCode(seen.code)
            }
            wrong = seen is Seen.Wrong
        }
    }
}

/**
 * L'image de la caméra arrière, lue par CameraX : mise au point et rotation comprises. Hors de l'écran, le lecteur
 * lâche la caméra, et ne la reprend que si elle est [free] : il la prendrait sinon à une prise lancée entre-temps.
 */
@Composable
fun ScanCamera(journal: Journal, free: () -> Boolean, onSeen: (Seen) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val seen by rememberUpdatedState(onSeen)
    var failed by remember { mutableStateOf(false) }
    val controller = remember { LifecycleCameraController(context) }
    DisposableEffect(owner) {
        val worker = Executors.newSingleThreadExecutor()
        val reader = QrReader()
        controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
        controller.setEnabledUseCases(LifecycleCameraController.IMAGE_ANALYSIS)
        controller.imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        // Assez fin pour lire le carré sans coller le téléphone à l'écran de l'ordinateur.
        controller.imageAnalysisResolutionSelector = ResolutionSelector.Builder().setResolutionStrategy(
            ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
        ).build()
        var images = 0
        controller.setImageAnalysisAnalyzer(worker) { image ->
            if (images++ == 0) journal.note("lecteur", "première image ${image.width}x${image.height}")
            image.use { look(it, reader) }?.let { s ->
                journal.note("lecteur", "carré de Témoin lu : ${s is Seen.Code}, image n° $images")
                context.mainExecutor.execute { seen(s) }
            }
        }
        controller.initializationFuture.addListener({
            failed = !controller.hasBack()
            journal.note("lecteur", if (failed) "caméra refusée" else "ouvert")
        }, context.mainExecutor)
        val screen = onScreen(free, { controller.bindToLifecycle(owner) }, controller::unbind)
        owner.lifecycle.addObserver(screen) // déjà à l'écran : dit aussitôt
        onDispose {
            owner.lifecycle.removeObserver(screen)
            controller.unbind()
            worker.shutdown()
        }
    }
    if (failed) Text(stringResource(R.string.scan_failed), Modifier.padding(24.dp), fontSize = 18.sp)
    else AndroidView({
        PreviewView(it).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            this.controller = controller
        }
    }, Modifier.fillMaxSize())
}

/** [take] la caméra quand l'écran se montre, si elle est [free] à cet instant, et la [leave] quand il disparaît. */
internal fun onScreen(free: () -> Boolean, take: () -> Unit, leave: () -> Unit) = LifecycleEventObserver { _, event ->
    if (event == Lifecycle.Event.ON_START && free()) take()
    if (event == Lifecycle.Event.ON_STOP) leave()
}

private fun LifecycleCameraController.hasBack() = try {
    hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
} catch (_: IllegalStateException) { // CameraX n'a pas démarré : l'écran le dit
    false
}

private fun look(image: ImageProxy, reader: QrReader): Seen? {
    val plane = image.planes[0]
    val gris = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
    return reader.read(gris, plane.rowStride, image.width, image.height)
}
