package org.temoin.essai.first

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.temoin.contrat.Journal
import org.temoin.essai.take.Failure
import org.temoin.essai.take.TakeController
import org.temoin.essai.take.TakeState

/** Les quatre pages du premier lancement, dans l'ordre. */
enum class Page {
    PERMISSIONS, COMPUTER, TRIAL, QUICK;

    /** La suivante. Null : c'est fini. Sans ordinateur relié, la vidéo d'essai n'aurait nulle part où arriver. */
    fun next(linked: Boolean): Page? = when (this) {
        PERMISSIONS -> COMPUTER
        COMPUTER -> if (linked) TRIAL else QUICK
        TRIAL -> QUICK
        QUICK -> null
    }

    fun before(linked: Boolean): Page? = when (this) {
        PERMISSIONS -> null
        COMPUTER -> PERMISSIONS
        TRIAL -> COMPUTER
        QUICK -> if (linked) TRIAL else COMPUTER
    }

    companion object {
        /** Témoin fermé au milieu : reprendre à la première chose qui reste à faire. */
        fun first(allowed: Boolean, linked: Boolean) = when {
            !allowed -> PERMISSIONS
            !linked -> COMPUTER
            else -> TRIAL
        }
    }
}

/** La vidéo d'essai de 5 secondes. Est-elle arrivée ? L'envoi le dit, pas elle. */
sealed interface Trial {
    data object None : Trial
    data object Running : Trial
    data class Filmed(val take: String) : Trial
    data class Failed(val why: Failure) : Trial
}

/**
 * Le premier lancement. [used] : Témoin a déjà filmé, ou est déjà relié. Une mise à jour ne le montre donc jamais à qui
 * s'en sert déjà : le jour venu, l'écran Filmer doit s'ouvrir tout de suite. Installée par-dessus la 0.9.1, elle le
 * montre : rien n'en est repris, ni l'ordinateur relié, ni le code ([oldCode]).
 */
class FirstRun(
    context: Context, private val takes: TakeController, private val journal: Journal,
    private val scope: CoroutineScope, used: Boolean,
) {
    private val saved = context.getSharedPreferences("premier-lancement", Context.MODE_PRIVATE)

    /** Un code d'arrêt existait dans la 0.9.1, posée ici avant : sans un mot, la personne s'y fierait encore. */
    val oldCode =
        !context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("stop_pin", null).isNullOrEmpty()
    private val flow = MutableStateFlow<Trial>(Trial.None)
    val trial: StateFlow<Trial> = flow.asStateFlow()
    private var run: Job? = null
    private val shown = MutableStateFlow<Page?>(null)

    /** La page à l'écran ; null : aucune. Gardée ici, elle se ferme aussi quand l'écran ne regarde pas. */
    val page: StateFlow<Page?> = shown.asStateFlow()

    /** Noté dès la première ouverture : relié puis fermé par Android, Témoin doit reprendre où l'on en était. */
    var needed = if (saved.contains(NEEDED)) saved.getBoolean(NEEDED, false) else !used
        private set

    init {
        if (!saved.contains(NEEDED)) keep(needed)
        // Une vraie prise, d'où qu'elle vienne : Témoin sert déjà, les pages ne reviennent plus devant le bouton rouge.
        scope.launch { takes.state.collect { if (it.filming && flow.value != Trial.Running) finish() } }
    }

    /** Témoin s'ouvre pour la première fois, ou a été fermé au milieu. */
    fun begin(allowed: Boolean, linked: Boolean) {
        if (needed && shown.value == null) shown.value = Page.first(allowed, linked)
    }

    fun show(page: Page?) { shown.value = page }

    private fun keep(value: Boolean) {
        needed = value
        saved.edit().putBoolean(NEEDED, value).apply()
    }

    /** Vu jusqu'au bout, ou laissé de côté. */
    fun finish() {
        if (needed) {
            journal.note("premier lancement", "terminé")
            keep(false)
        }
        run?.cancel()
        flow.value = Trial.None
        shown.value = null
    }

    /** Il se revoit depuis l'aide : la vidéo d'essai de l'autre fois n'y est plus. */
    fun again() {
        journal.note("premier lancement", "revu")
        flow.value = Trial.None
        shown.value = Page.PERMISSIONS
    }

    /** Bouton rapide touché pendant la vidéo d'essai : il se passe quelque chose, elle ne s'arrête plus seule. */
    fun forReal() {
        if (flow.value != Trial.Running) return
        journal.note("premier lancement", "la vidéo d'essai devient une vraie prise")
        finish()
    }

    /** L'état [state] raconte-t-il la vidéo d'essai ? Celui d'une autre vidéo doit rester affiché. */
    fun tells(state: TakeState) = when (val t = flow.value) {
        is Trial.Filmed -> (state as? TakeState.Done)?.take == t.take
        is Trial.Failed -> (state as? TakeState.Failed)?.why == t.why
        else -> false
    }

    /** Aucune caméra ne répond. */
    fun noCamera() { flow.value = Trial.Failed(Failure.CAMERA) }

    /**
     * [ask] demande la prise, comme le bouton rouge. Elle s'arrête d'elle-même, même si l'écran s'éteint entre-temps.
     * Une prise déjà en cours n'est jamais touchée : ce serait un moyen d'arrêter sans le code.
     */
    fun film(ask: () -> Unit) {
        if (takes.state.value.busy) return
        run?.cancel()
        flow.value = Trial.Running
        ask()
        run = scope.launch {
            val began = takes.state.first { it !is TakeState.Starting }
            if (began is TakeState.Recording) {
                val over = withTimeoutOrNull(TRIAL_MS) {
                    takes.state.first { (it as? TakeState.Recording)?.since != began.since }
                }
                if (over == null) takes.stop("fin de la vidéo d'essai")
            }
            flow.value = when (val end = takes.state.first { !it.busy }) {
                is TakeState.Done -> Trial.Filmed(end.take)
                is TakeState.Failed -> Trial.Failed(end.why)
                else -> Trial.None
            }
            journal.note("premier lancement", "vidéo d'essai : ${flow.value}")
        }
    }

    companion object {
        const val TRIAL_MS = 5_000L
        private const val NEEDED = "a-montrer"
    }
}
