package org.temoin.envoi

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import org.temoin.Notice
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import java.io.File
import java.util.Locale

/** Où en est la liaison avec l'ordinateur, d'après sa dernière réponse. */
enum class Link { UNKNOWN, GOOD, SILENT, FULL, PASSWORD, STRANGER }

/**
 * [take] : dernière prise faite depuis l'ouverture de l'application, et [safeUntilMs] la durée déjà à l'abri depuis son
 * début. [arrived] : prises arrivées en entier depuis l'ouverture. [light] : arrivées
 * au moins en copie légère. [lost] : augmente quand l'ordinateur en a perdu.
 */
data class SendState(
    val link: Link = Link.UNKNOWN, val take: String? = null, val safeUntilMs: Long = 0,
    val arrived: Set<String> = emptySet(), val lost: Int = 0, val light: Set<String> = emptySet(),
)

/** Envoie sans cesse ce qui attend, dans l'ordre, et recommence jusqu'à confirmation. Un seul envoi à la fois. */
class Sender(
    private val computer: Computer, private val outbox: Outbox, private val journal: Journal,
    private val now: () -> Long = System::currentTimeMillis,
) {
    init { computer.absent = outbox::recreated }

    /** Désigne l'ordinateur, sans rien dévoiler de lui. */
    val id get() = computer.id
    private val flow = MutableStateFlow(SendState())
    val state: StateFlow<SendState> = flow.asStateFlow()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val figures = Figures()
    private var lastTroubleAt = 0L
    private var contactAt = 0L

    /** Change tant que l'envoi avance : fichiers confirmés, et octets partis d'un gros fichier pas encore fini. */
    val progress: Pair<Long, Long> get() = keptCount to computer.sentBytes
    @Volatile private var keptCount = 0L

    /** L'application est à l'écran : prendre des nouvelles de l'ordinateur même s'il n'y a rien à envoyer. */
    @Volatile var watched = false
        set(on) {
            field = on
            if (on) wake.trySend(Unit)
        }

    /** Une prise commence, ou n'a finalement rien donné (null) : ce qui est dit à l'abri est désormais la sienne. */
    fun expect(take: String?) = flow.update { it.copy(take = take, safeUntilMs = 0) }

    /** Premier morceau inscrit : elle passe devant tout, même une grosse vidéo en route. */
    fun follow(take: File, list: Manifest, light: Manifest? = null) {
        outbox.follow(take, list, light)
        underway?.takeIf { it.first.take != take.name }?.second?.cancel()
    }

    @Volatile private var underway: Pair<Parcel, Job>? = null

    /** Null si cet envoi a été abandonné pour laisser passer une prise qui commence. */
    private suspend fun sendOrYield(p: Parcel): Answer? = coroutineScope {
        val work = async { computer.send(p.path, p.content) }
        underway = p to work
        try {
            work.await()
        } catch (e: CancellationException) {
            ensureActive() // tout l'envoi s'arrête : ne pas continuer
            null
        } finally {
            underway = null
        }
    }

    /**
     * Prises que l'ordinateur n'a plus, parmi celles qu'il avait confirmées. À demander application ouverte. [marks] :
     * seulement celles d'un avis, qui a pu tarder ; entre-temps la vidéo est peut-être revenue. [found] : leur nombre,
     * dit même si la question est interrompue. Oubliées une par une, elles ne seraient plus jamais demandées.
     */
    suspend fun missing(marks: Set<String>? = null, found: (Int) -> Unit) {
        var n = 0
        try {
            for (take in outbox.arrivedHere()) {
                if (marks != null && Notice.mark(take) !in marks) continue
                // Aussitôt, une par une : la personne est peut-être en train de supprimer celles « à l'abri ».
                if (computer.holds(take) == false) n += lose(listOf(take))
            }
        } finally {
            found(n)
        }
    }

    /** Avis reçu application fermée : ces prises n'y sont plus. Rien n'est demandé au réseau. */
    fun noticed(marks: Set<String>): Int = lose(outbox.arrivedHere().filter { Notice.mark(it) in marks })

    /**
     * Nombre de prises entières qui viennent d'être perdues là-bas : dite par les deux chemins, une prise compte une
     * fois. Une prise qui n'y était qu'en copie légère repart toute seule : la personne n'a rien à faire.
     */
    private fun lose(takes: List<String>): Int {
        if (takes.isEmpty()) return 0
        val whole = takes.count(outbox::gone)
        val gone = takes.toSet()
        flow.update { it.copy(arrived = it.arrived - gone, light = it.light - gone, lost = it.lost + 1) }
        wake.trySend(Unit)
        return whole
    }

    /** Clé des avis de cet ordinateur ; null s'il n'en envoie pas. */
    suspend fun noticeKey(): String? {
        if (computer.noticeKey == null) learn(computer.ask())
        return computer.noticeKey
    }

    suspend fun tellAddress(address: ByteArray): Answer = computer.tellAddress(address)

    fun again(take: String, app: String): Boolean = outbox.again(take, app).also { poke() }

    /** Vrai si c'est dit, ou s'il n'y a rien à dire (prise absente là-bas, logiciel plus ancien). */
    suspend fun tellGone(take: String): Boolean = computer.tellGone(take)

    /** Un morceau de plus, une liste finie : ne pas attendre. */
    fun poke() { wake.trySend(Unit) }

    /**
     * Le téléphone change de réseau. Avec Tailscale, la connexion survit au passage du Wi-Fi aux données mobiles : un
     * gros envoi commencé continuerait sur le forfait. S'il n'est plus permis, il s'arrête et la suite est rechoisie.
     */
    fun networkChanged(allowed: Allowed = Allowed.ALL) {
        computer.networkChanged()
        allowedChanged(allowed)
    }

    /** La personne change d'avis sur ce qui peut partir. Le réseau, lui, reste le même. */
    fun allowedChanged(allowed: Allowed) {
        underway?.takeIf { it.first.forbidden(allowed) }?.second?.cancel()
        wake.trySend(Unit)
    }

    /** « Vérifier », à la demande de la personne. */
    suspend fun check(): Answer = computer.check().also {
        learn(it)
        wake.trySend(Unit)
    }

    /** Résumé des envois depuis le précédent résumé, pour le diagnostic. */
    fun figures(): String = "${figures.take()} ; à l'abri jusqu'à ${flow.value.safeUntilMs} ms, ${flow.value.link}"

    /** Ne s'arrête jamais de lui-même : une erreur imprévue est racontée, puis l'envoi reprend. */
    suspend fun run() {
        while (true) {
            try {
                send()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                journal.note("envoi", "erreur imprévue, nouvel essai dans $LONG_PAUSE_MS ms", e)
                delay(LONG_PAUSE_MS)
            }
        }
    }

    private suspend fun send() {
        var pause = FIRST_PAUSE_MS
        var failingSince = 0L
        while (true) {
            val parcel = outbox.next()
            if (parcel == null) {
                if (watched && now() - contactAt > IDLE_MS / 2) learn(computer.ask())
                // Rien à envoyer et application fermée : ne rien faire du tout, ni réseau ni réveil, pour la batterie.
                if (!watched && !outbox.later()) wake.receive() else withTimeoutOrNull(IDLE_MS) { wake.receive() }
                continue
            }
            val began = now()
            val before = computer.created
            val answer = sendOrYield(parcel)
            if (computer.created != before) outbox.recreated(parcel.take) // même abandonné en route
            if (answer == null) continue // une prise commence : elle passe devant
            val arrival = outbox.answered(parcel, answer)
            if (answer == Answer.Kept) keptCount++
            note(parcel, answer, now() - began)
            outbox.safe()?.let { (take, us) ->
                flow.update { if (it.take == take) it.copy(safeUntilMs = us / 1000) else it }
            }
            if (arrival == Arrival.LIGHT) {
                journal.note("envoi", "${parcel.take} : copie légère arrivée en entier ; ${figures()}")
                flow.update { it.copy(light = it.light + parcel.take) }
            }
            if (arrival == Arrival.WHOLE) {
                journal.note("envoi", "${parcel.take} : tout est arrivé ; ${figures()}")
                flow.update { it.copy(arrived = it.arrived + parcel.take, light = it.light + parcel.take) }
            }
            learn(answer)
            if (answer == Answer.Kept || answer is Answer.Refused) {
                pause = FIRST_PAUSE_MS
                failingSince = 0
                continue
            }
            if (failingSince == 0L) failingSince = now()
            if (answer == Answer.WrongPassword) delay(LONG_PAUSE_MS) // insister ne changera rien
            // Réveillé (nouveau morceau, réseau revenu) : réessayer tout de suite, sans allonger l'attente.
            val woken = withTimeoutOrNull(pause) { wake.receive() } != null
            val most = if (now() - failingSince < 600_000) SHORT_PAUSE_MS else LONG_PAUSE_MS
            pause = if (woken) FIRST_PAUSE_MS else minOf(pause * 2, most)
        }
    }

    private fun learn(answer: Answer) {
        contactAt = now()
        val link = when (answer) {
            Answer.Kept, is Answer.Refused -> Link.GOOD
            Answer.Full -> Link.FULL
            Answer.WrongPassword -> Link.PASSWORD
            Answer.Stranger -> Link.STRANGER
            is Answer.Busy, is Answer.Silent -> Link.SILENT
        }
        val before = flow.value.link
        if (link == before) return
        journal.note("envoi", "liaison : $before puis $link ($answer)")
        flow.update { it.copy(link = link) }
    }

    /** Chaque réussite va dans le résumé ; un échec est raconté, sans remplir le diagnostic pendant une coupure. */
    private fun note(p: Parcel, answer: Answer, ms: Long) {
        figures.add(answer == Answer.Kept, p.content.size, ms)
        if (answer == Answer.Kept || now() - lastTroubleAt < 10_000 && answer !is Answer.Refused) return
        lastTroubleAt = now()
        journal.note("envoi", "${p.take}/${p.name}, ${p.content.size / 1000} ko : $answer après $ms ms")
    }

    private class Figures {
        private var good = 0
        private var bad = 0
        private var bytes = 0L
        private var ms = 0L
        private var worst = 0L

        @Synchronized
        fun add(kept: Boolean, size: Long, took: Long) {
            if (!kept) {
                bad++
                return
            }
            good++
            bytes += size
            ms += took
            worst = maxOf(worst, took)
        }

        @Synchronized
        fun take(): String {
            val text = "%d envois, %.1f Mo, %d ms en moyenne, %d ms au plus, %d échecs".format(
                Locale.ROOT, good, bytes / 1e6, if (good > 0) ms / good else 0, worst, bad,
            )
            good = 0
            bad = 0
            bytes = 0
            ms = 0
            worst = 0
            return text
        }
    }

    private companion object {
        const val FIRST_PAUSE_MS = 1_000L
        const val SHORT_PAUSE_MS = 5_000L
        const val LONG_PAUSE_MS = 30_000L
        const val IDLE_MS = 20_000L
    }
}
