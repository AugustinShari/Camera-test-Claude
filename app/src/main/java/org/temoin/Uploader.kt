package org.temoin

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Files d'envoi persistantes (Q19, Q20, Q22) : une file indépendante par destination (NAS, ordinateur, S3…),
 * pour qu'une destination en panne ne bloque pas l'autre. Le travail est fait par [UploadLoop] ; cette classe
 * l'accroche à Android : réglages, type de réseau, retour du réseau, messages à l'écran.
 */
class Uploader(private val context: Context, private val root: File, private val settings: Settings, private val scope: CoroutineScope) {
    private val wakes = HashMap<String, Channel<Unit>>()
    private val jobs = HashMap<String, Job>()
    private val errors = ConcurrentHashMap<String, String>()
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    /** Destinations gardées tant que les réglages ne changent pas : les connexions sécurisées restent ouvertes entre deux morceaux. */
    private var cache: Pair<String, List<Destination>>? = null
    @Synchronized fun destinations(): List<Destination> {
        val sig = settings.destinationSignature()
        cache?.let { if (it.first == sig) return it.second }
        settings.replacedDestinations().forEach { UploadPlan.forget(root, it) } // nouvel appareil : tout ce qui est encore sur le téléphone lui sera envoyé
        return Destination.configured(settings).also { cache = sig to it }
    }

    private val loop = UploadLoop(root, object : UploadLoop.Env {
        override fun destination(id: String) = destinations().firstOrNull { it.id == id } ?: run { forget(id); null }
        override fun metered() = this@Uploader.metered()
        override val fullOnMobile get() = settings.fullOnMobile
        override val encrypt get() = encrypting()
        override fun live() = RecorderState.currentSession.value
        override fun sent(f: File, d: Destination) {
            if (f.name.endsWith(".mp4") || f.name.endsWith(".age")) RecorderState.uploaded.value += 1
            if (d.id == "pc" && d.assembles != settings.pcAssembles) settings.pcAssembles = d.assembles
            val s = sessionOf(f)
            // Téléphone presque plein pendant une prise : les morceaux de CETTE prise déjà reçus partout laissent la place aux suivants,
            // sinon le tournage s'arrêterait. Les autres prises ne sont jamais touchées sans le réglage prévu pour cela.
            if (settings.deleteAfterUpload || s.name == RecorderState.currentSession.value && root.usableSpace < LOW_SPACE) cleanup(s)
            countsWanted.trySend(Unit)
        }
        override fun message(d: Destination, text: String?) {
            if (text == null) errors.remove(d.id) else errors[d.id] = text
            RecorderState.uploadError.value = errors.values.joinToString("\n").ifEmpty { null }
        }
        override fun hint(d: Destination) =
            if (Net.isTailscaleHost(d.host) && !Net.tailscaleActive(context)) " Tailscale n'est pas connecté sur ce téléphone : ouvrez l'app Tailscale." else ""
    })

    /** Réseau revenu ou changé (Wi-Fi ↔ 4G, Tailscale connecté) : relancer tout de suite, sans attendre le prochain essai. */
    private inner class Watch : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { scope.launch(Dispatchers.IO) { destinations().forEach { it.networkChanged() }; poke() } }
    }
    private val defaultWatch = Watch()
    /** Avec un VPN (Tailscale), Android ne signale pas le retour du Wi-Fi ou de la 4G qui le porte : on les surveille aussi. */
    private val physicalWatch = Watch()
    private var watching = false

    @Synchronized
    fun start() {
        if (!watching) {
            watching = runCatching { cm.registerDefaultNetworkCallback(defaultWatch) }.isSuccess
            runCatching { cm.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), physicalWatch) } // hors VPN par défaut
        }
        for (d in destinations()) {
            if (jobs[d.id]?.isActive == true) continue
            val ch = Channel<Unit>(Channel.CONFLATED).also { wakes[d.id] = it }
            jobs[d.id] = scope.launch(Dispatchers.IO) { loop.run(d.id, ch) }
        }
        if (counter?.isActive != true) counter = scope.launch(Dispatchers.IO) { for (u in countsWanted) { val t = System.nanoTime(); updateCounts(); delay(pause(t, 1_000)) } }
        countsWanted.trySend(Unit)
        if (!settings.storageConfigured) RecorderState.uploadError.value = NO_STORAGE
    }

    fun stop() { for (w in listOf(defaultWatch, physicalWatch)) runCatching { cm.unregisterNetworkCallback(w) }; watching = false }

    @Synchronized fun poke() { wakes.values.forEach { it.trySend(Unit) }; countsWanted.trySend(Unit) }
    @Synchronized private fun forget(id: String) { jobs.remove(id); wakes.remove(id); errors.remove(id) }

    private fun encrypting() = settings.ageRecipients.any { runCatching { Age.parseRecipient(it) }.isSuccess }
    private fun metered() = cm.isActiveNetworkMetered
    private fun sessionOf(f: File): File { var d = f.parentFile!!; while (d.parentFile != root && d.parentFile != null) d = d.parentFile!!; return d }

    /** Suppression locale (réglage) : seulement les vidéos dont PLUS AUCUNE destination n'a besoin, jamais la prise en cours de finalisation. */
    private fun cleanup(session: File) {
        if (session.name in RecorderState.finalizing.value) return
        UploadPlan.deletable(session, destinations().map { it.id to it.assembles }).forEach { it.delete() }
    }

    /** Compteurs de l'écran d'accueil, recalculés au plus une fois par seconde et hors des voies d'envoi. */
    private val countsWanted = Channel<Unit>(Channel.CONFLATED)
    private var counter: Job? = null

    /**
     * Compte aussi les vidéos en clair qui attendent d'être chiffrées : elles ne sont pas encore à l'abri. Un seul calcul à la fois : un ancien,
     * plus lent, écraserait le dernier. Appelé aussi quand l'envoi se termine : [counter] s'arrête avec lui, et l'accueil dirait « 1 en attente » pour toujours.
     */
    fun updateCounts() = synchronized(countsWanted) {
        val dests = destinations(); val m = metered(); val live = RecorderState.currentSession.value
        fun left(d: Destination?, metered: Boolean, mobile: Boolean) =
            UploadPlan.pending(root, d?.id ?: "none", metered, mobile, encrypt = false, live = live, assembling = d?.assembles == true).filter { !it.name.endsWith(".json") }
                // Prises qu'on a fait semblant de retirer : elles partent toujours, mais l'accueil n'en parle plus. « 1 en attente » au moins, comme la notification.
                .let { l -> val hidden = RecorderState.hidden.value; if (hidden.isEmpty() || l.isEmpty()) l.size else l.count { sessionOf(it).name !in hidden }.coerceAtLeast(1) }
        val counts = dests.map { d -> left(d, false, true) to left(d, m, settings.fullOnMobile) }.ifEmpty { listOf(left(null, false, true) to 0) }
        RecorderState.pending.value = counts.maxOf { it.first }
        RecorderState.waitingWifi.value = m && !settings.fullOnMobile && counts.any { (all, now) -> now < all }
    }

    companion object {
        const val NO_STORAGE = "Aucun stockage configuré : les vidéos restent sur le téléphone."
        const val LOW_SPACE = 500L * 1024 * 1024

        /**
         * Nombre de fichiers encore attendus quelque part, y compris ce qui attend le Wi-Fi ou d'être chiffré.
         * [metered] : ne compter que ce qui peut partir sur ce type de réseau (vrai = données mobiles).
         */
        fun left(root: File, settings: Settings, dests: List<Destination> = Destination.configured(settings), metered: Boolean? = null) = dests.sumOf {
            UploadPlan.pending(root, it.id, metered ?: false, metered == null || settings.fullOnMobile, encrypt = false, assembling = it.assembles).size
        }

    }

    fun left(metered: Boolean? = null) = left(root, settings, destinations(), metered)

    /** Attend que tout soit envoyé : le service reste là et envoie dès le retour du Wi-Fi. */
    suspend fun drain() { while (true) { val t = System.nanoTime(); if (left() == 0) { updateCounts(); return }; delay(pause(t, 3_000)) } }

    /** Avec des dizaines d'heures en attente, compter prend du temps : jamais plus d'un vingtième du temps à compter. */
    private fun pause(since: Long, least: Long) = maxOf(least, (System.nanoTime() - since) / 50_000)
}
