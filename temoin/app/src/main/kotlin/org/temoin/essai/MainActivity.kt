package org.temoin.essai

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Surface
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.temoin.PairingCode
import org.temoin.capture.CameraInfo
import org.temoin.essai.take.DeviceTilt
import org.temoin.essai.take.TakeState
import org.temoin.essai.take.Video
import org.temoin.essai.ui.TemoinScreens
import org.temoin.essai.ui.TemoinTheme
import org.temoin.essai.ui.share
import java.io.File

/** La seule fenêtre. Relie les écrans aux pièces de [TemoinApp] et à Android. */
class MainActivity : ComponentActivity() {
    val app get() = application as TemoinApp
    private lateinit var tilt: DeviceTilt
    private var held = false
    var cameraAllowed by mutableStateOf(false)
        private set
    var cameraRefused by mutableStateOf(false)
        private set

    /** « Vérifier » a été touché, et l'ordinateur n'a pas encore répondu. */
    var checking by mutableStateOf(false)
        private set

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        app.diagnostics.note("autorisations", answers.entries.joinToString {
            "${it.key.substringAfterLast('.')} ${it.value}"
        })
        cameraRefused = answers[Manifest.permission.CAMERA] == false &&
            !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        cameraAllowed = allowed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        tilt = DeviceTilt(this)
        lifecycleScope.launch { app.takes.state.collect(::holdScreen) }
        setContent { TemoinTheme { TemoinScreens(this) } }
    }

    /** Pendant une prise, l'écran garde le sens du départ, comme la vidéo. */
    private fun holdScreen(state: TakeState) {
        val filming = state is TakeState.Starting || state is TakeState.Recording
        if (filming == held) return
        held = filming
        // Le sens est nommé : « verrouillé » suivrait l'écran de verrouillage, toujours droit (vu en vrai, 24/12/2026).
        requestedOrientation = if (!filming) ActivityInfo.SCREEN_ORIENTATION_SENSOR else when (turns()) {
            Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    override fun onStart() {
        super.onStart()
        cameraAllowed = allowed()
        tilt.start()
        app.takes.visible(true)
        app.sending.visible(true)
        app.diagnostics.note("écran", "visible, sens ${turns()}")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val size = "${newConfig.screenWidthDp}x${newConfig.screenHeightDp}"
        app.diagnostics.note("écran", "sens ${turns()}, $size, téléphone tenu à ${tilt.degrees(turns())}°")
    }

    override fun onStop() {
        tilt.stop()
        app.takes.visible(false)
        app.sending.visible(false)
        app.diagnostics.note("écran", "quitté ou éteint")
        super.onStop()
    }

    private fun allowed() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun turns(): Int = display?.rotation ?: 0

    fun askPermissions() = ask.launch(
        listOfNotNull(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null,
        ).toTypedArray(),
    )

    fun openSettings() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    fun film(camera: CameraInfo) = app.takes.ask(camera, tilt.degrees(turns()))

    fun link(code: PairingCode) {
        app.sending.link(code)
        checkComputer()
    }

    fun openTailscale() = try {
        startActivity(app.sending.tailscale.open())
    } catch (e: ActivityNotFoundException) { // ni boutique, ni navigateur
        app.diagnostics.note("Tailscale", "rien pour l'ouvrir", e)
    }

    fun checkComputer() {
        if (checking) return
        checking = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { app.sending.check() }
            } finally {
                checking = false
            }
        }
    }

    fun sendAgain(video: Video) {
        lifecycleScope.launch {
            val going = withContext(Dispatchers.IO) { app.takes.sendAgain(video.take) }
            app.diagnostics.note("envoi", "${video.take} à renvoyer, demandé par la personne : $going")
            changes++
        }
    }

    /** Augmente à chaque suppression ou renvoi : la liste se relit. */
    var changes by mutableStateOf(0)
        private set

    fun delete(videos: List<Video>) {
        lifecycleScope.launch {
            val proof = Owner(this@MainActivity).prove(getString(R.string.delete_prove))
            app.diagnostics.note("suppression", "${videos.size} demandées, empreinte ou code : $proof")
            val text = when (proof) {
                Proof.NO_LOCK -> getString(R.string.delete_no_lock)
                Proof.REFUSED -> getString(R.string.delete_refused)
                Proof.GIVEN -> {
                    val n = withContext(Dispatchers.IO) { app.takes.delete(videos.map { it.take }) }
                    changes++
                    resources.getQuantityString(R.plurals.deleted, n, n)
                }
            }
            Toast.makeText(this@MainActivity, text, Toast.LENGTH_LONG).show()
        }
    }

    fun shareVideo(video: Video) = share(this, video.file, "video/mp4", getString(R.string.share_video))

    /** [take] null : les dernières utilisations, réunies en un fichier. */
    fun shareDiagnostic(take: String?) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { take?.let(app.diagnostics::of) ?: bundle() }
            share(this@MainActivity, file, "text/plain", getString(R.string.share_diagnostic))
        }
    }

    suspend fun readDiagnostic(): List<String> = withContext(Dispatchers.IO) { bundle().readLines() }

    private fun bundle(): File = File(cacheDir, "partage").let { dir ->
        dir.deleteRecursively()
        app.diagnostics.bundle(dir)
    }

    fun playFailed(video: Video, why: String) {
        app.diagnostics.note("lecture", "${video.take} : $why")
        Toast.makeText(this, R.string.play_failed, Toast.LENGTH_LONG).show()
    }
}
