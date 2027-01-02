package org.temoin.essai.stop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.temoin.essai.CameraWindow
import org.temoin.essai.Owner
import org.temoin.essai.Proof
import org.temoin.essai.R

/** Les phrases de la question : [prove] sur celle d'Android, le reste sur le clavier de Témoin. */
enum class Why(val topic: String, val prove: Int, val finger: Int, val no: Int, val refused: Int) {
    DELETE("suppression", R.string.delete_prove, R.string.delete_finger, R.string.delete_no, R.string.delete_refused),
    LINK("ordinateur", R.string.link_prove, R.string.link_finger, R.string.code_cancel, R.string.link_refused),
    UNLINK("ordinateur", R.string.unlink_prove, R.string.unlink_finger, R.string.code_cancel, R.string.link_refused),
}

/** Ce qui attend la preuve. [count] : combien de vidéos partiraient. */
class Demand(val why: Why, val count: Int = 0, val action: () -> Unit)

/**
 * Prouver que c'est bien la personne, avant de supprimer (D15, D25) ou de changer d'ordinateur (D19, D26). Dès qu'un
 * code d'arrêt existe : l'empreinte, sinon ce code, et jamais celui du téléphone, qu'un proche peut connaître.
 * Sans code d'arrêt, l'empreinte ou le code du téléphone.
 */
class OwnerAsk(private val window: CameraWindow) {
    private val code get() = window.app.stopCode

    /** Les questions d'Android ; un Android imité ne sait pas les poser. */
    internal var prove: suspend (String) -> Proof = { Owner(window).proveByFinger(it, R.string.code_type) }
    internal var provePhone: suspend (String) -> Proof = { Owner(window).prove(it) }

    /** Ce que le clavier affiché ferait. Null : pas de clavier. */
    var asked by mutableStateOf<Demand?>(null)
        private set

    val typed = TypedCode(window)
    private var question: Job? = null

    fun ask(demand: Demand) {
        val own = code.exists.value
        val what = if (demand.why == Why.DELETE) "${demand.count} demandées" else "${demand.why} demandé"
        demand.note("$what, code d'arrêt : ${if (own) "oui" else "non"}")
        question?.cancel() // restée sans réponse, elle empêcherait d'en poser une autre
        if (!own) return byPhone(demand)
        typed.fresh()
        asked = demand
        finger()
    }

    /** L'empreinte est demandée d'abord ; le clavier attend dessous, pour le doigt absent, refusé ou mal lu. */
    fun finger() {
        val demand = asked ?: return
        if (question?.isActive == true) return
        question = window.lifecycleScope.launch {
            val proof = prove(window.getString(demand.why.prove))
            demand.note("empreinte : $proof")
            when (proof) {
                Proof.GIVEN -> {
                    code.forgive()
                    done(demand)
                }
                Proof.REFUSED -> Unit // le clavier est là
                Proof.NO_LOCK, Proof.NO_FINGER ->
                    if (asked === demand) window.say(window.getString(R.string.ask_only_code))
            }
        }
    }

    fun type(digits: String) {
        val demand = asked ?: return
        typed.type(digits) {
            if (asked !== demand) return@type // le clavier a été fermé entre-temps
            demand.note("bon code")
            done(demand)
        }
    }

    /** « Garder », « Annuler », ou une prise commence : plus rien ne doit pouvoir se faire. */
    fun close() {
        question?.cancel()
        asked = null
    }

    /** Écran quitté ou éteint : le clavier ne reste pas. La question d'Android continue, et le bon doigt répond. */
    fun leave() { asked = null }

    private fun byPhone(demand: Demand) {
        question = window.lifecycleScope.launch {
            val proof = provePhone(window.getString(demand.why.prove))
            demand.note("empreinte ou code du téléphone : $proof")
            when {
                proof == Proof.GIVEN -> act(demand)
                proof != Proof.NO_LOCK -> window.say(window.getString(demand.why.refused))
                demand.why == Why.DELETE -> window.say(window.getString(R.string.delete_no_lock))
                // Sans verrouillage, ce téléphone n'a rien à demander : la confirmation déjà donnée suffit.
                else -> act(demand)
            }
        }
    }

    private fun done(demand: Demand) {
        asked = null
        act(demand)
    }

    /** Une prise a pu commencer par la touche latérale, question ouverte : ni ordinateur ni vidéo ne changent alors. */
    private fun act(demand: Demand) {
        if (window.app.takes.state.value.filming) demand.note("abandonné : une vidéo est en cours") else demand.action()
    }

    private fun Demand.note(text: String) = window.app.diagnostics.note(why.topic, text)
}
