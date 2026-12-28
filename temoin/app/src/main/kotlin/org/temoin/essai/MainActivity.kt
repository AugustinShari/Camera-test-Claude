package org.temoin.essai

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.temoin.PairingCode
import org.temoin.essai.take.Video
import org.temoin.essai.ui.Place
import org.temoin.essai.ui.QuickActions
import org.temoin.essai.ui.TemoinScreens
import org.temoin.essai.ui.TemoinTheme
import org.temoin.essai.ui.share
import java.io.File

/** La fenêtre principale. Relie les écrans aux pièces de [TemoinApp] et à Android. */
class MainActivity : CameraWindow() {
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

    /** Écran demandé par la fenêtre rapide, une fois le téléphone déverrouillé. */
    var wanted by mutableStateOf<Place?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) wanted = place(intent)
        setContent { TemoinTheme { TemoinScreens(this) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        wanted = place(intent)
    }

    fun askPermissions() = ask.launch(
        listOfNotNull(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null,
        ).toTypedArray(),
    )

    fun openSettings() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    fun link(code: PairingCode) {
        app.sending.link(code)
        checkComputer()
    }

    val quickActions by lazy {
        QuickActions(
            tile = if (Build.VERSION.SDK_INT >= 33) app.quick::askTile else null,
            icon = app.quick::icon,
            phone = { startActivity(Intent(Settings.ACTION_SETTINGS)) },
            samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true),
        )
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

    /**
     * Cette fenêtre est ouverte à toutes les applications : un nom inconnu, ou piégé, n'ouvre rien de particulier, et
     * une prise en cours garde l'écran.
     */
    private fun place(intent: Intent): Place? = try {
        val name = if (app.takes.state.value.busy) null else intent.getStringExtra(PLACE)
        Place.entries.find { it.name == name }
    } catch (e: RuntimeException) { // contenu illisible : une prise en cours ne doit pas en souffrir
        app.diagnostics.note("écran", "demande illisible", e)
        null
    }

    companion object {
        private const val PLACE = "écran"

        fun at(context: Context, place: Place): Intent =
            Intent(context, MainActivity::class.java).putExtra(PLACE, place.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
