package org.temoin.essai.stop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.temoin.essai.CameraWindow
import org.temoin.essai.Owner
import org.temoin.essai.Proof
import org.temoin.essai.R
import org.temoin.essai.take.TakeState

/**
 * Le doigt est resté sur le bouton rouge : arrêter, ou d'abord demander le code (S6). Le seul chemin par lequel une
 * personne arrête une prise, dans la fenêtre principale comme par-dessus l'écran verrouillé.
 */
class StopAsk(private val window: CameraWindow) {
    private val takes get() = window.app.takes
    private val code get() = window.app.stopCode

    /** Le départ de la prise pour laquelle le clavier est affiché : il ne reste pas pour la suivante. */
    private var asked by mutableStateOf<Long?>(null)

    fun open(state: TakeState) = state is TakeState.Recording && state.since == asked

    /** Le dernier code tapé était mauvais. */
    var wrong by mutableStateOf(false)
        private set

    /** Un code est regardé, ou une empreinte attendue. */
    var busy by mutableStateOf(false)
        private set

    fun held() {
        if (!code.exists.value) return takes.stop("appui long")
        window.app.diagnostics.note("code d'arrêt", "demandé")
        wrong = false
        asked = began()
    }

    fun close() { asked = null }

    fun type(typed: String) = once { take ->
        when (withContext(Dispatchers.Default) { code.attempt(typed) }) {
            Answer.GOOD -> stop("bon code", take)
            Answer.WRONG -> wrong = true
            Answer.WAIT -> Unit // l'écran compte les secondes
        }
    }

    fun finger() = once { take ->
        val proof = Owner(window).proveByFinger(window.getString(R.string.code_stop_prove))
        window.app.diagnostics.note("code d'arrêt", "empreinte à la place du code : $proof")
        when (proof) {
            Proof.GIVEN -> {
                code.forgive()
                stop("empreinte", take)
            }
            Proof.REFUSED -> window.say(window.getString(R.string.code_goes_on))
            Proof.NO_LOCK -> window.say(window.getString(R.string.code_only))
        }
    }

    private fun stop(why: String, take: Long?) {
        close()
        if (began() == take) takes.stop(why)
    }

    /** Une réponse à la fois, et pour la prise qui était en cours quand on l'a demandée. */
    private fun once(ask: suspend (Long?) -> Unit) {
        if (busy) return
        busy = true
        val take = began()
        window.lifecycleScope.launch {
            try {
                ask(take)
            } finally {
                busy = false
            }
        }
    }

    /** L'heure de départ de la prise en cours, qui la distingue des autres. */
    private fun began() = (takes.state.value as? TakeState.Recording)?.since
}
