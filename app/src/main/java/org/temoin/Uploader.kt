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
    @Synchronized private fun destinations(): List<Destination> {
        val sig = settings.destinationSignature()
        cache?.let { if (it.first == sig) return it.second }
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
            if (settings.deleteAfterUpload) cleanup(sessionOf(f))
            updateCounts()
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
        scope.launch(Dispatchers.IO) { updateCounts() }
        if (!settings.storageConfigured) RecorderState.uploadError.value = NO_STORAGE
    }

    fun stop() { for (w in listOf(defaultWatch, physicalWatch)) runCatching { cm.unregisterNetworkCallback(w) }; watching = false }

    @Synchronized fun poke() { wakes.values.forEach { it.trySend(Unit) }; scope.launch(Dispatchers.IO) { updateCounts() } }
    @Synchronized private fun forget(id: String) { jobs.remove(id); wakes.remove(id); errors.remove(id) }

    private fun encrypting() = settings.ageRecipients.any { runCatching { Age.parseRecipient(it) }.isSuccess }
    private fun metered() = cm.isActiveNetworkMetered
    private fun sessionOf(f: File): File { var d = f.parentFile!!; while (d.parentFile != root && d.parentFile != null) d = d.parentFile!!; return d }

    /** Suppression locale (réglage) : seulement les vidéos dont PLUS AUCUNE destination n'a besoin, jamais la prise en cours de finalisation. */
    private fun cleanup(session: File) {
        if (session.name == RecorderState.finalizingSession.value) return
        UploadPlan.deletable(session, destinations().map { it.id to it.assembles }).forEach { it.delete() }
    }

    private fun updateCounts() {
        val dests = destinations(); val enc = encrypting(); val m = metered()
        val counts = dests.map { d ->
            UploadPlan.pending(root, d.id, false, true, enc, assembling = d.assembles).count { !it.name.endsWith(".json") } to
                UploadPlan.pending(root, d.id, m, settings.fullOnMobile, enc, assembling = d.assembles).count { !it.name.endsWith(".json") }
        }.ifEmpty { listOf(UploadPlan.pending(root, "none", false, true, enc).count { !it.name.endsWith(".json") } to 0) }
        RecorderState.pending.value = counts.maxOf { it.first }
        RecorderState.waitingWifi.value = m && !settings.fullOnMobile && counts.any { (all, now) -> now < all }
    }

    companion object { const val NO_STORAGE = "Aucun stockage configuré : les vidéos restent sur le téléphone." }

    suspend fun drainThenIdle(onEmpty: () -> Unit) {
        while (true) {
            // Tout compte, y compris ce qui attend le Wi-Fi : le service reste là et envoie dès le retour du Wi-Fi.
            val left = destinations().sumOf { UploadPlan.pending(root, it.id, metered = false, fullOnMobile = true, encrypt = encrypting(), assembling = it.assembles).size }
            if (left == 0) break
            delay(3_000)
        }
        onEmpty()
    }
}
