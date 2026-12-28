package org.temoin.essai.quick

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.temoin.capture.Facing
import org.temoin.essai.CameraWindow
import org.temoin.essai.MainActivity
import org.temoin.essai.take.TakeState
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { follow() }
        setContent { TemoinTheme { Film(this, { unlockTo(Place.VIDEOS) }, { unlockTo(Place.SETTINGS) }) } }
        if (savedInstanceState == null) begin()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        begin()
    }

    private fun begin() {
        val byIcon = intent.component?.className == QuickButtons.ICON
        val caller = if (byIcon) caller() else null
        val what = Opening.of(byIcon, intent.action == FILM, fromSystem(caller))
        val by = if (byIcon) "icône ouverte par $caller" else "tuile ou notification"
        app.diagnostics.note("départ rapide", "$by, téléphone verrouillé : ${guard.isKeyguardLocked} : $what")
        val state = app.takes.state.value
        when {
            what == Opening.FILM && !allowed() -> { // jamais ouvert, ou autorisation retirée
                buzz.failed()
                unlockTo(Place.FILM)
            }
            what == Opening.FILM && !state.busy -> film()
            what == Opening.READY || !state.busy -> open(Place.FILM)
        }
    }

    private fun film() {
        val camera = app.takes.camera(Facing.BACK) ?: return buzz.failed()
        pending = true
        val asked = askedAt()
        lifecycleScope.launch {
            tilt.settle() // sinon une vidéo filmée couché partirait droite
            // Android refuse la caméra à une fenêtre pas encore visible. Écran éteint entre-temps : on n'attend pas,
            // sinon la prise partirait à l'allumage suivant, peut-être des heures plus tard.
            val gone = withTimeoutOrNull(5_000) {
                lifecycle.withResumed { app.takes.ask(camera, tilt.degrees(turns()), asked, quick = true) }
            } == null
            pending = false
            if (!gone) return@launch
            app.diagnostics.note("départ rapide", "abandonné, l'écran n'est pas venu")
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
        app.takes.state.collect { now ->
            if (before != null && before !is TakeState.Recording && now is TakeState.Recording) buzz.started()
            if (before != null && before !is TakeState.Failed && now is TakeState.Failed) buzz.failed()
            before = now
            leaveIfIdle()
        }
    }

    override fun onStop() {
        super.onStop()
        leaveIfIdle()
    }

    /** Écran éteint hors d'une prise : à l'allumage suivant, c'est l'écran verrouillé qui revient. */
    private fun leaveIfIdle() {
        val seen = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (!seen && !pending && !unlocking && !app.takes.state.value.busy) finish()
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

    /** Qui a ouvert l'icône, d'après Android. Un nom écrit par l'application elle-même ne vaut rien. */
    private fun caller(): String? = try {
        if (intent.hasExtra(Intent.EXTRA_REFERRER) || intent.hasExtra(Intent.EXTRA_REFERRER_NAME)) null
        else referrer?.takeIf { it.scheme == "android-app" }?.host
    } catch (e: RuntimeException) { // contenu illisible, donc piégé : la prise en cours ne doit pas en souffrir
        app.diagnostics.note("départ rapide", "demande illisible", e)
        null
    }

    private fun fromSystem(caller: String?): Boolean {
        if (caller == null) return false
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val screen = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (caller == "android" || caller == screen) return true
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
