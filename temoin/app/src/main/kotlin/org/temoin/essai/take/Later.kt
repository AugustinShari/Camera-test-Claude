package org.temoin.essai.take

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.temoin.contrat.Journal
import org.temoin.essai.send.CatchUpJob
import org.temoin.essai.send.Sending
import java.time.LocalDateTime

/** Ce qui se fait après coup : finir les prises coupées, et prévoir les réveils tant qu'il reste à envoyer. */
internal class Later(
    private val context: Context, private val library: Library, private val sending: Sending,
    private val journal: Journal, private val busy: () -> Boolean, private val filming: () -> String?,
) {
    private val repairs = Mutex()

    private val flow = MutableStateFlow(0)

    /** Augmente à chaque passage : la liste des vidéos se relit. */
    val repaired: StateFlow<Int> = flow.asStateFlow()

    /** Prises coupées ou pas encore recollées. Une fois à la fois, et jamais pendant une prise. */
    suspend fun repair() = repairs.withLock {
        try {
            library.recover(filming)
        } catch (e: Exception) { // dossier illisible : ne jamais faire tomber une prise en cours
            journal.note("reprise", "interrompue", e)
        }
        flow.update { it + 1 }
        sending.poke()
        plan()
    }

    /** Ce que l'ordinateur a reçu ou perdu change ce qu'il reste à faire. [idle] : attend la fin de la prise. */
    fun watch(scope: CoroutineScope, idle: suspend () -> Unit) {
        scope.launch { sending.choice.drop(1).collect { plan() } } // le réveil n'attend plus la même chose
        scope.launch {
            sending.state.map { it.arrived }.distinctUntilChanged().filter { it.isNotEmpty() }.collect { takes ->
                takes.forEach { library.tidy(it) }
                plan()
                idle()
                repairAgain() // ses morceaux ne sont plus à garder : il y a peut-être assez de place, maintenant
            }
        }
        scope.launch { // une vidéo vient de disparaître là-bas : si elle repart toute seule, le réveil doit suivre
            sending.state.map { it.lost }.distinctUntilChanged().collect { if (it > 0) plan() }
        }
        scope.launch {
            sending.state.map { it.light }.distinctUntilChanged().collect { takes ->
                idle() // la fin de la liste arrive avant que la vidéo ne soit assemblée
                // En Wi-Fi la suite arrive déjà : les réveils prévus au départ suffisent.
                if (takes.isNotEmpty() && sending.state.value.waitsWifi) plan(soon = true)
            }
        }
    }

    /** « Rouvrez Témoin : il essaiera encore », même si Android l'avait gardé en mémoire. */
    suspend fun repairAgain() { if (library.unfinished(filming())) repair() }

    /**
     * Android ne réveille Témoin que s'il reste une vidéo à envoyer, et de moins en moins souvent. Seule la haute
     * qualité attend : pas de réveil avant le Wi-Fi. [soon] : une copie légère vient d'arriver, la suite partira dès le
     * retour du Wi-Fi. Demandé une seule fois par prise : un ordinateur éteint ferait sinon des réveils en boucle.
     * Un appel à la fois : regarder ce qui reste puis agir, sans qu'un autre ne passe entre les deux. Un réveil restait
     * sinon prévu alors que tout venait d'arriver.
     */
    @Synchronized
    fun plan(soon: Boolean = false) {
        if (busy()) return
        val last = if (library.waiting()) library.lastWaiting() else null
        if (last == null) return CatchUpJob.cancelAll(context)
        val recent = last.isAfter(LocalDateTime.now().minusHours(2))
        val wifi = !library.waiting(sending.choice.value.allowed(metered = true))
        if (soon && wifi) CatchUpJob.planForWifi(context, journal)
        CatchUpJob.planAgain(context, journal, if (recent) CatchUpJob.OFTEN_MS else CatchUpJob.RARELY_MS, wifi)
    }
}
