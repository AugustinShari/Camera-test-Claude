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
import org.temoin.essai.take.Video

/**
 * Prouver que c'est bien la personne, avant de supprimer (D15, D25). Dès qu'un code d'arrêt existe : l'empreinte, sinon
 * ce code, et jamais celui du téléphone, qu'un proche peut connaître. Sans code d'arrêt, l'empreinte ou le code du
 * téléphone. [erase] : supprimer, une fois la preuve donnée.
 */
class DeleteAsk(private val window: CameraWindow, private val erase: (List<Video>) -> Unit) {
    private val code get() = window.app.stopCode

    /** Les questions d'Android ; un Android imité ne sait pas les poser. */
    internal var prove: suspend (String) -> Proof = { Owner(window).proveByFinger(it, R.string.code_type) }
    internal var provePhone: suspend (String) -> Proof = { Owner(window).prove(it) }

    /** Ce que le clavier affiché ferait supprimer. Null : pas de clavier. */
    var asked by mutableStateOf<List<Video>?>(null)
        private set

    val typed = TypedCode(window)
    private var question: Job? = null

    fun ask(videos: List<Video>) {
        note("${videos.size} demandées, code d'arrêt : ${if (code.exists.value) "oui" else "non"}")
        question?.cancel() // restée sans réponse, elle empêcherait d'en poser une autre
        if (!code.exists.value) return byPhone(videos)
        typed.fresh()
        asked = videos
        finger()
    }

    /** L'empreinte est demandée d'abord ; le clavier attend dessous, pour le doigt absent, refusé ou mal lu. */
    fun finger() {
        val videos = asked ?: return
        if (question?.isActive == true) return
        question = window.lifecycleScope.launch {
            val proof = prove(window.getString(R.string.delete_prove))
            note("empreinte : $proof")
            when (proof) {
                Proof.GIVEN -> {
                    code.forgive()
                    done(videos)
                }
                Proof.REFUSED -> Unit // le clavier est là
                Proof.NO_LOCK, Proof.NO_FINGER ->
                    if (asked === videos) window.say(window.getString(R.string.delete_only_code))
            }
        }
    }

    fun type(digits: String) {
        val videos = asked ?: return
        typed.type(digits) {
            if (asked !== videos) return@type // « Garder » a été touché entre-temps
            note("bon code")
            done(videos)
        }
    }

    /** « Garder », ou une prise commence : plus rien ne doit pouvoir supprimer. */
    fun close() {
        question?.cancel()
        asked = null
    }

    /** Écran quitté ou éteint : le clavier ne reste pas. La question d'Android continue, et le bon doigt supprime. */
    fun leave() { asked = null }

    private fun byPhone(videos: List<Video>) {
        question = window.lifecycleScope.launch {
            val proof = provePhone(window.getString(R.string.delete_prove))
            note("empreinte ou code du téléphone : $proof")
            when (proof) {
                Proof.GIVEN -> erase(videos)
                Proof.NO_LOCK -> window.say(window.getString(R.string.delete_no_lock))
                Proof.REFUSED, Proof.NO_FINGER -> window.say(window.getString(R.string.delete_refused))
            }
        }
    }

    private fun done(videos: List<Video>) {
        asked = null
        erase(videos)
    }

    private fun note(text: String) = window.app.diagnostics.note("suppression", text)
}
