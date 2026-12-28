package org.temoin.essai.quick

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.lifecycle.withStarted
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.temoin.capture.CameraInfo
import org.temoin.capture.Facing
import org.temoin.essai.CameraWindow
import org.temoin.essai.MainActivity
import org.temoin.essai.take.TakeState
import org.temoin.essai.ui.Alone
import org.temoin.essai.ui.Film
import org.temoin.essai.ui.Place
import org.temoin.essai.ui.TemoinTheme

/**
 * Filmer en un geste, même téléphone verrouillé (F3). La seule fenêtre de Témoin qui passe par-dessus l'écran
 * verrouillé : elle ne sait montrer que l'image, l'état et l'arrêt. Les vidéos et les réglages sont dans l'autre, qui
 * demande de déverrouiller (S2).
 */
class QuickActivity : CameraWindow() {
    private val guard by lazy { getSystemService(KeyguardManager::class.java) }
    private val buzz by lazy { Buzz(this) }

    /** Une prise est demandée, et n'a pas encore commencé. */
    private var pending = false

    /** Le code du téléphone est demandé. */
    private var unlocking = false

    /** Plus à l'écran, après y avoir été. À l'ouverture, la fenêtre n'est pas encore visible : elle doit rester. */
    private var hidden = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val asked = demand()
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { follow() }
        setContent {
            TemoinTheme { Alone(this) { Film(this, { unlockTo(Place.VIDEOS) }, { unlockTo(Place.SETTINGS) }) } }
        }
        onBackPressedDispatcher.addCallback(this) { // fermée en pleine prise, elle ne vibrerait plus
            if (pending || app.takes.state.value.busy) moveTaskToBack(true) else finish()
        }
        if (savedInstanceState == null) begin(asked)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        begin(intent)
    }

    private fun begin(asked: Intent) {
        val byIcon = asked.component?.className == QuickButtons.ICON
        val caller = if (byIcon) referrer?.host else null // d'après Android : la demande gardée est vide
        val what = Opening.of(byIcon, asked.action == FILM, fromSystem(caller))
        val by = if (byIcon) "icône ouverte par $caller" else "tuile ou notification"
        val state = app.takes.state.value
        app.diagnostics.note("départ rapide", "$by, téléphone verrouillé : ${guard.isKeyguardLocked} : $what, $state")
        if (pending) return // déjà demandée, elle va partir
        if (what == Opening.FILM && state is TakeState.Recording) buzz.started() // ça filme déjà
        when {
            // Lancée dans Témoin : pour la voir et l'arrêter, il faut déverrouiller (S2).
            state.filming && !app.takes.quick -> open(Place.FILM)
            state.filming -> Unit
            what == Opening.FILM && !allowed() -> { // jamais ouvert, ou autorisation retirée
                buzz.failed()
                unlockTo(Place.FILM)
            }
            what == Opening.FILM -> start()
            what == Opening.READY && guard.isKeyguardLocked -> { // le bouton n'est pas reconnu : ne pas laisser croire
                buzz.failed()
                unlockTo(Place.FILM)
            }
            what == Opening.READY || !state.busy -> open(Place.FILM)
        }
    }

    /** Refilmer, par le bouton rouge. */
    override fun film(camera: CameraInfo) = app.takes.ask(camera, tilt.degrees(turns()), quick = true)

    private fun start() {
        val camera = app.takes.camera(Facing.BACK) ?: return buzz.failed()
        pending = true
        val asked = askedAt()
        lifecycleScope.launch {
            // La fin de la vidéo précédente, longue à assembler si elle a duré une heure.
            withTimeoutOrNull(60_000) { app.takes.state.first { !it.busy } }
            // Android refuse la caméra à une fenêtre pas encore visible. Écran éteint entre-temps : on n'attend pas,
            // sinon la prise partirait à l'allumage suivant, peut-être des heures plus tard.
            val gone = app.takes.state.value.busy || withTimeoutOrNull(5_000) {
                lifecycle.withStarted { } // avant, le téléphone ne dit pas comment il est tenu
                tilt.settle() // sinon une vidéo filmée couché partirait droite
                lifecycle.withResumed { app.takes.ask(camera, tilt.degrees(turns()), asked, quick = true) }
            } == null
            pending = false
            if (!gone) return@launch
            app.diagnostics.note("départ rapide", "abandonné : ${app.takes.state.value}, ${lifecycle.currentState}")
            buzz.failed()
            leaveIfIdle()
        }
    }

    /** L'appui lui-même n'est pas daté. S'il vient d'ouvrir Témoin, il précède son démarrage. */
    private fun askedAt(): Long {
        val now = SystemClock.elapsedRealtime()
        return Process.getStartElapsedRealtime().takeIf { now - it < 5_000 } ?: now
    }

    /** Vibre au départ ou à l'échec, puis rend l'écran verrouillé dès que plus personne ne regarde. */
    private suspend fun follow() {
        var before: TakeState? = null // ce qui s'est passé avant cette fenêtre ne vibre pas
        app.takes.state.collectLatest { now ->
            if (before != null && before !is TakeState.Recording && now is TakeState.Recording) buzz.started()
            if (before is TakeState.Recording && (now as? TakeState.Finishing)?.storageFull == true) buzz.failed()
            val lost = now is TakeState.Failed && !now.why.kept // gardée : ce n'est pas « rien n'est filmé »
            if (before != null && before !is TakeState.Failed && lost) buzz.failed()
            before = now
            leaveIfIdle()
            if (now is TakeState.Starting) {
                delay(4_000) // la caméra se fait attendre, prise par une autre application : rien n'est encore filmé
                buzz.failed()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        hidden = false
    }

    override fun onStop() {
        super.onStop()
        hidden = true
        leaveIfIdle()
    }

    /** Écran éteint hors d'une prise : à l'allumage suivant, c'est l'écran verrouillé qui revient. */
    private fun leaveIfIdle() {
        if (hidden && !pending && !unlocking && !app.takes.state.value.busy) finish()
    }

    private fun unlockTo(place: Place) {
        if (!guard.isKeyguardLocked) return open(place)
        unlocking = true
        guard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = open(place)
            override fun onDismissCancelled() = still()
            override fun onDismissError() = still()

            private fun still() {
                unlocking = false
                leaveIfIdle()
            }
        })
    }

    private fun open(place: Place) {
        startActivity(MainActivity.at(this, place))
        finish()
    }

    /**
     * L'icône a-t-elle été ouverte par le téléphone lui-même ? Android ne nomme que les applications du système et
     * l'écran d'accueil (déclaré dans le manifeste) ; les autres restent sans nom, donc refusées.
     */
    private fun fromSystem(caller: String?): Boolean {
        if (caller == null) return false
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val screen = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (caller == "android") return !Opening.anyoneCanBeAndroid(Build.VERSION.SDK_INT, Build.VERSION.SECURITY_PATCH)
        if (caller == screen) return true
        return try {
            packageManager.getApplicationInfo(caller, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
        } catch (e: PackageManager.NameNotFoundException) { // Android ne nous laisse pas la voir : ce n'est pas lui
            app.diagnostics.note("départ rapide", "origine inconnue", e)
            false
        }
    }

    companion object {
        private const val FILM = "org.temoin.essai.FILMER"

        /** Fermée aux autres applications : cette demande ne peut venir que de Témoin ou d'Android. */
        fun film(context: Context) = show(context).setAction(FILM)

        fun show(context: Context): Intent =
            Intent(context, QuickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
