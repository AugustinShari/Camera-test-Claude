package org.temoin.essai

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.temoin.PairingCode
import org.temoin.capture.Facing
import org.temoin.essai.take.Video
import org.temoin.essai.ui.Alone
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
        mute = !microphoneAllowed()
        answered++
    }

    /** Augmente à chaque réponse donnée à Android : le premier lancement continue. */
    var answered by mutableStateOf(0)
        private set

    /** Écran demandé par la fenêtre rapide, une fois le téléphone déverrouillé. */
    var wanted by mutableStateOf<Place?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val asked = demand()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) wanted = place(asked)
        if (wanted == null) app.first.begin(allowed(), app.sending.linked)
        setContent { TemoinTheme { Alone(this) { TemoinScreens(this) } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        wanted = place(intent)
    }

    private var soundAsked = false

    /** Micro refusé, ou donné « cette fois » : sans nouvelle question, toutes les vidéos suivantes seraient muettes. */
    override fun onStart() {
        super.onStart()
        if (soundAsked || !cameraAllowed || !mute || app.takes.state.value.busy) return
        soundAsked = true
        ask.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
    }

    fun askPermissions() = ask.launch(
        listOfNotNull(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null,
        ).toTypedArray(),
    )

    fun openSettings() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    /** Le code lu est celui d'un autre ordinateur que le sien : [replace] attend sa réponse. */
    var stranger by mutableStateOf<PairingCode?>(null)
        private set

    /**
     * L'ordinateur du code recevrait toutes les vidéos : toujours avec l'empreinte, même le premier, même celui d'avant
     * dont l'adresse a changé. Pour un autre que le sien, on demande d'abord.
     */
    fun link(code: PairingCode) {
        if (app.sending.isAnother(code)) stranger = code else asOwner(R.string.link_prove) { join(code) }
    }

    private fun join(code: PairingCode) {
        app.sending.link(code)
        checkComputer()
    }

    fun replace(yes: Boolean) {
        val code = stranger ?: return
        stranger = null
        if (yes) asOwner(R.string.link_prove) { join(code) }
    }

    fun unlink() = asOwner(R.string.unlink_prove) { app.sending.unlink() }

    /** Avec l'empreinte ou le code du téléphone : quelques secondes de téléphone emprunté ne doivent pas suffire. */
    private fun asOwner(why: Int, action: () -> Unit) {
        lifecycleScope.launch {
            val proof = Owner(this@MainActivity).prove(getString(why))
            app.diagnostics.note("ordinateur", "changement demandé, empreinte ou code : $proof")
            // Sans verrouillage, ce téléphone n'a rien à demander : la confirmation déjà donnée suffit.
            if (proof == Proof.GIVEN || proof == Proof.NO_LOCK) return@launch action()
            say(getString(R.string.link_refused))
        }
    }

    /** L'empreinte vient d'être donnée : un nouveau code d'arrêt peut être tapé. */
    var choosingCode by mutableStateOf(false)
        private set

    fun chooseCode() = byFinger(R.string.code_prove) { choosingCode = true }
    fun removeCode() = byFinger(R.string.code_remove_prove) {
        say(getString(if (app.stopCode.remove()) R.string.code_removed else R.string.code_not_removed))
    }

    /** [code] null : la personne y renonce, l'ancien reste. */
    fun newCode(code: String?) {
        if (!choosingCode) return
        choosingCode = false
        if (code == null) return
        lifecycleScope.launch {
            val done = withContext(Dispatchers.Default) { app.stopCode.create(code) }
            say(getString(if (done) R.string.code_created else R.string.code_not_written))
        }
    }

    /** Sans empreinte enregistrée, n'importe qui poserait un code, et l'oublier serait sans remède : refusé. */
    private fun byFinger(why: Int, action: () -> Unit) {
        lifecycleScope.launch {
            val proof = Owner(this@MainActivity).proveByFinger(getString(why))
            app.diagnostics.note("code d'arrêt", "changement demandé, empreinte : $proof")
            when (proof) {
                Proof.GIVEN -> action()
                Proof.REFUSED -> say(getString(R.string.link_refused))
                Proof.NO_LOCK, Proof.NO_FINGER -> say(getString(R.string.code_no_finger))
            }
        }
    }

    override fun onStop() {
        choosingCode = false // quelqu'un d'autre pourrait reprendre le téléphone : redemander l'empreinte
        super.onStop()
    }

    private val leave = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    /** Android retire la caméra à une application restée des mois sans être ouverte : le jour venu, rien ne filme. */
    val forgettable get() = !packageManager.isAutoRevokeWhitelisted

    fun stayAwake() = try {
        leave.launch(IntentCompat.createManageUnusedAppRestrictionsIntent(this, packageName))
    } catch (e: RuntimeException) { // réglage absent de ce téléphone
        app.diagnostics.note("bouton rapide", "réglage des applications inutilisées introuvable", e)
        openSettings()
    }

    fun quickActions(awake: (() -> Unit)?) = QuickActions(
        tile = if (Build.VERSION.SDK_INT >= 33) app.quick::askTile else null,
        icon = app.quick::icon,
        phone = { startActivity(Intent(Settings.ACTION_SETTINGS)) },
        samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true),
        awake = awake,
    )

    fun openTailscale() = try {
        startActivity(app.sending.tailscale.open())
    } catch (e: ActivityNotFoundException) { // ni boutique, ni navigateur
        app.diagnostics.note("Tailscale", "rien pour l'ouvrir", e)
    }

    /** La personne s'envoie l'adresse, par le moyen de son choix : elle est trop longue à recopier. */
    fun shareInstaller() {
        val text = getString(R.string.installer_text, getString(R.string.installer_page))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, getString(R.string.installer_title)))
    }

    /** La vidéo d'essai du premier lancement, comme avec le bouton rouge. */
    fun filmTrial() {
        val camera = Facing.entries.firstNotNullOfOrNull(app.takes::camera) ?: return app.first.noCamera()
        app.first.film { film(camera) }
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
                Proof.REFUSED, Proof.NO_FINGER -> getString(R.string.delete_refused)
                Proof.GIVEN -> {
                    val n = withContext(Dispatchers.IO) { app.takes.delete(videos) }
                    changes++
                    resources.getQuantityString(R.plurals.deleted, n, n) +
                        if (n < videos.size) " " + getString(R.string.delete_kept) else ""
                }
            }
            say(text)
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
        say(getString(R.string.play_failed))
    }

    /**
     * Toute application peut ouvrir cette fenêtre : une prise en cours garde l'écran, et le lecteur de carré, qui relie
     * un ordinateur, ne s'ouvre que d'ici.
     */
    private fun place(asked: Intent) =
        FROM_OUTSIDE.find { it.name == asked.action && !app.takes.state.value.busy }

    companion object {
        private val FROM_OUTSIDE = listOf(Place.FILM, Place.VIDEOS, Place.SETTINGS)

        fun at(context: Context, place: Place): Intent =
            Intent(context, MainActivity::class.java).setAction(place.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
