package org.temoin.essai.stop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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

    /** La question d'empreinte d'Android ; un Android imité ne sait pas la poser. */
    internal var prove: suspend (String) -> Proof = { Owner(window).proveByFinger(it, R.string.code_type) }

    /** Le départ de la prise pour laquelle le clavier est affiché : il ne reste pas pour la suivante. */
    private var asked by mutableStateOf<Long?>(null)

    fun open(state: TakeState) = state is TakeState.Recording && state.since == asked

    /** Le dernier code tapé était mauvais. */
    var wrong by mutableStateOf(false)
        private set

    /** Un code est regardé. */
    var busy by mutableStateOf(false)
        private set

    /** La question d'empreinte posée. Elle n'éteint pas le clavier : Android peut la perdre sans jamais répondre. */
    private var question: Job? = null

    /** L'empreinte est demandée d'abord ; le clavier attend dessous, pour le doigt absent, refusé ou mal lu. */
    fun held() {
        if (!code.exists.value) return halt("appui long")
        window.app.diagnostics.note("code d'arrêt", "demandé")
        question?.cancel() // restée sans réponse, elle empêcherait d'en poser une autre
        wrong = false
        asked = began()
        finger()
    }

    /** Une question d'empreinte continue : écran éteint juste après le bon doigt, il arrête quand même. */
    fun close() { asked = null }

    /** Un code à la fois, et pour la prise qui était en cours quand on l'a tapé. */
    fun type(typed: String) {
        if (busy) return
        busy = true
        val take = began()
        window.lifecycleScope.launch {
            try {
                when (withContext(Dispatchers.Default) { code.attempt(typed) }) {
                    Answer.GOOD -> stop("bon code", take)
                    Answer.WRONG -> wrong = true
                    Answer.WAIT -> Unit // l'écran compte les secondes
                }
            } finally {
                busy = false
            }
        }
    }

    fun finger() {
        if (question?.isActive == true) return
        val take = began() ?: return
        question = window.lifecycleScope.launch {
            val asking = this
            val over = launch { // prise finie d'elle-même : la question n'a plus d'objet
                takes.state.first { began(it) != take }
                asking.cancel()
            }
            val proof = prove(window.getString(R.string.code_stop_prove))
            over.cancel()
            window.app.diagnostics.note("code d'arrêt", "empreinte à la place du code : $proof")
            when (proof) {
                Proof.GIVEN -> {
                    code.forgive()
                    stop("empreinte", take)
                }
                Proof.REFUSED -> Unit // le clavier est là, et dit que la vidéo continue
                Proof.NO_LOCK, Proof.NO_FINGER -> say(R.string.code_only, take)
            }
        }
    }

    private fun stop(why: String, take: Long?) {
        close()
        if (began() == take) halt(why)
    }

    private fun halt(why: String) {
        window.app.buzz.stopped()
        takes.stop(why)
    }

    /** Seulement si c'est encore vrai, et si quelqu'un regarde : au rallumage, ce ne le serait peut-être plus. */
    private fun say(text: Int, take: Long) {
        val seen = window.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (seen && began() == take) window.say(window.getString(text))
    }

    /** L'heure de départ de la prise en cours, qui la distingue des autres. */
    private fun began(state: TakeState = takes.state.value) = (state as? TakeState.Recording)?.since
}
