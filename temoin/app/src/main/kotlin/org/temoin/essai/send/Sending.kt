package org.temoin.essai.send

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.temoin.PairingCode
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.envoi.Allowed
import org.temoin.envoi.Computer
import org.temoin.envoi.Link
import org.temoin.envoi.Outbox
import org.temoin.envoi.SendState
import org.temoin.envoi.Sender
import java.io.File

/** Ce que les écrans savent de l'envoi. [link] null : aucun ordinateur relié. */
data class Shelter(
    val link: Link?, val online: Boolean = true, val take: String? = null, val safeUntilMs: Long = 0,
    val arrived: Set<String> = emptySet(), val lost: Int = 0,
    /** Données mobiles, et la personne n'y veut que la copie légère : la haute qualité attend un Wi-Fi. */
    val waitsWifi: Boolean = false,
    /** Prises arrivées au moins en copie légère. */
    val light: Set<String> = emptySet(),
    /** Le micro n'est pas autorisé : à dire avant de filmer. */
    val mute: Boolean = false,
) {
    /** L'ordinateur ne veut plus de ce téléphone, ou n'est plus le même : rien ne repartira sans relier à nouveau. */
    val refused get() = link == Link.PASSWORD || link == Link.STRANGER

    /** Tout ce qui pouvait partir de cette prise maintenant est arrivé. */
    fun done(take: String) = take in arrived || waitsWifi && take in light

    /** Rien n'avance vers l'ordinateur. Sans ordinateur relié, il n'y a rien à attendre. */
    val halted get() = link != null && link != Link.GOOD && link != Link.UNKNOWN

    /** Rien n'avance, et même pas une copie légère de cette prise n'est arrivée. */
    fun stuck(take: String) = halted && take !in arrived && take !in light
}

/** Donne à l'envoi ce qui vient du téléphone : quel ordinateur, quel réseau, quelle prise. */
class Sending(
    context: Context, private val prises: File, private val journal: Journal,
    private val onMissing: (Int) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = ComputerStore(File(context.noBackupFilesDir, "ordinateur.txt"), journal)
    private val sockets = PhoneSockets(journal)
    private val mobile = MobileChoices(context)
    val choice: StateFlow<MobileChoice> = mobile.state
    private val network = NetworkWatch(context, journal) {
        sender.value?.networkChanged(choice.value.allowed(it))
    }
    private val sender = MutableStateFlow<Sender?>(null)
    private var job: Job? = null
    private var watched = false
    private var news: Job? = null
    private val line = NoticeLine(context, journal)
    val tailscale = Tailscale(context)
    private val farewells = Farewells(File(context.noBackupFilesDir, "a-annoncer.txt"), journal)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<Shelter> = combine(
        sender.flatMapLatest { it?.state ?: flowOf(null) }, network.online, network.metered, choice,
    ) { s, online, metered, choice ->
        shelter(s, online, metered && choice.waitsWifi)
    }.stateIn(scope, SharingStarted.Eagerly, Shelter(null))

    /** Désigne l'ordinateur relié, sans rien dévoiler de lui. Null : aucun. */
    val computer get() = sender.value?.id
    val linked get() = computer != null

    /** Ce qui a le droit de partir en ce moment. */
    fun allowed(): Allowed = choice.value.allowed(network.metered.value)

    /** Hors de la maison. Null : aucun ordinateur relié. */
    fun outside(): Outside? = if (linked) store.read()?.let { tailscale.state(it.urls) } else null

    private fun shelter(s: SendState?, online: Boolean, waitsWifi: Boolean) = if (s == null) Shelter(null, online) else
        Shelter(s.link, online, s.take, s.safeUntilMs, s.arrived, s.lost, waitsWifi, s.light)

    fun start() {
        network.start()
        store.read()?.let(::use)
        journal.note("envoi", if (linked) "un ordinateur est relié" else "aucun ordinateur relié")
        journal.note("envoi", "en 4G ou 5G : ${choice.value}")
    }

    @Synchronized
    private fun use(code: PairingCode?) {
        job?.cancel()
        val before = sender.value?.id
        sender.value = code?.let {
            val computer = Computer(it, journal, sockets)
            val outbox = Outbox(prises, computer.id, journal, ::allowed)
            Sender(computer, outbox, journal)
        }
        if (before != null && before != sender.value?.id) line.close(before)
        if (network.online.value) line.settle()
        sender.value?.watched = watched
        job = sender.value?.let { s -> scope.launch { s.run() } }
    }

    /** Ce code est-il celui d'un autre ordinateur que celui qui est relié ? */
    fun isAnother(code: PairingCode) = 
        store.read()?.let { !it.fingerprint.equals(code.fingerprint, ignoreCase = true) } ?: false

    /** Relie l'ordinateur dont le code vient d'être lu, à la place du précédent s'il y en avait un. */
    fun link(code: PairingCode) {
        store.save(code)
        use(code)
        journal.note("envoi", "ordinateur relié, ${code.urls.size} adresses")
        if (watched) visible(true)
    }

    /** Ce qui attendait le Wi-Fi peut partir aussitôt, ou l'inverse. */
    fun choose(choice: MobileChoice) {
        mobile.choose(choice)
        journal.note("envoi", "en 4G ou 5G, choisi : $choice")
        // Ailleurs que sur le fil de l'écran : arrêter un envoi touche au réseau, et Android ferait planter Témoin.
        scope.launch { sender.value?.allowedChanged(allowed()) }
    }

    fun unlink() {
        store.clear()
        use(null)
        journal.note("envoi", "ordinateur retiré")
    }

    /** « Vérifier » : la réponse arrive dans [state]. */
    suspend fun check() {
        val answer = sender.value?.check()
        journal.note("envoi", "vérification demandée : $answer")
    }

    /** L'application est à l'écran ou non. À chaque ouverture, une seule fois : qu'a encore l'ordinateur ? */
    fun visible(on: Boolean) {
        watched = on
        sender.value?.watched = on
        news?.cancel()
        if (on && network.online.value) line.settle()
        if (on) news = scope.launch {
            state.first { it.link == Link.GOOD }
            val s = sender.value ?: return@launch
            farewells.tell { s.tellGone(it) }
            val key = s.noticeKey()
            if (key != null) line.open(s.id, key) else journal.note("avis", "cet ordinateur n'en envoie pas encore")
            s.missing { missing ->
                if (missing == 0) return@missing
                journal.note("envoi", "$missing vidéos ne sont plus sur l'ordinateur")
                onMissing(missing)
            }
        }
    }

    /** Adresse d'avis obtenue. Redonnée à chaque ouverture, jamais application fermée : elle ne communique pas. */
    fun noticeAddress(computer: String, address: ByteArray) {
        val s = sender.value?.takeIf { it.id == computer && watched } ?: return
        scope.launch { journal.note("avis", "adresse donnée à l'ordinateur : ${s.tellAddress(address)}") }
    }

    /** L'ordinateur prévient : certaines de ces vidéos ont pu être filmées ici. */
    fun noticed(computer: String, marks: Set<String>) {
        val s = sender.value?.takeIf { it.id == computer } ?: return
        // Application ouverte, l'ordinateur a le dernier mot : un avis retardé ment sur une vidéo renvoyée.
        if (watched) scope.launch { s.missing(marks) { tell(marks, it) } } else tell(marks, s.noticed(marks))
    }

    private fun tell(marks: Set<String>, missing: Int) {
        journal.note("avis", "reçu : ${marks.size} vidéos absentes de l'ordinateur, dont $missing de ce téléphone")
        if (missing > 0) onMissing(missing)
    }

    /** La personne a supprimé ces prises du téléphone : l'ordinateur saura qu'il a la seule copie. */
    fun removedHere(takes: List<String>) {
        farewells.add(takes)
        if (watched) visible(true)
    }

    /** « Renvoyer » une vidéo que l'ordinateur n'a pas. */
    fun again(take: String, app: String): Boolean = sender.value?.again(take, app) ?: false

    fun expect(take: String?) { sender.value?.expect(take) }
    fun follow(take: File, list: Manifest, light: Manifest?) { sender.value?.follow(take, list, light) }
    fun poke() { sender.value?.poke() }
    fun figures(): String = sender.value?.figures() ?: "aucun envoi"

    /**
     * Rend la main quand la dernière prise est arrivée, ou quand plus rien n'avance depuis [PATIENCE_MS]. L'état seul
     * ne suffit pas : à l'abri en copie légère, il ne change plus pendant que la haute qualité part. Seuls les fichiers
     * confirmés comptent : un envoi qui échoue sans fin garderait le téléphone éveillé toute la nuit.
     */
    suspend fun finish() {
        var seen: Any? = null
        var since = SystemClock.elapsedRealtime()
        while (true) {
            val s = state.value
            if (s.link == null || s.take == null || s.done(s.take)) return
            val now = s to sender.value?.progress?.first
            if (now != seen) {
                seen = now
                since = SystemClock.elapsedRealtime()
            } else if (SystemClock.elapsedRealtime() - since > PATIENCE_MS) return
            withTimeoutOrNull(2_000) { state.first { it != s } }
        }
    }

    /** Comme [finish], pour toutes les prises : vrai quand [waiting] ne trouve plus rien. */
    suspend fun finishAll(waiting: () -> Boolean): Boolean {
        var seen = 0L to 0L
        var since = SystemClock.elapsedRealtime()
        while (waiting()) {
            val sent = sender.value?.progress ?: return true
            val now = SystemClock.elapsedRealtime()
            if (sent != seen) {
                seen = sent
                since = now
            }
            if (now - since > QUIET_MS) return false // ordinateur éteint : ne pas vider la batterie
            delay(1_000)
        }
        return true
    }

    private companion object {
        const val PATIENCE_MS = 120_000L
        const val QUIET_MS = 30_000L
    }
}
