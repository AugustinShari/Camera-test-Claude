package org.temoin.essai.take

import android.content.Context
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

    /** Prises coupées ou pas encore recollées. Une fois à la fois. */
    suspend fun repair() = repairs.withLock {
        try {
            library.recover(filming)
        } catch (e: Exception) { // dossier illisible : ne jamais faire tomber une prise en cours
            journal.note("reprise", "interrompue", e)
        }
        sending.poke()
        plan()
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
