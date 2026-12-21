package org.temoin

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Files d'envoi persistantes (Q19, Q20, Q22) : une file indépendante par destination (NAS, S3…),
 * pour qu'une destination en panne ne bloque pas l'autre.
 * Ordre : version légère d'abord, puis manifestes, puis pleine qualité. En données mobiles, la
 * pleine qualité attend le Wi-Fi (sauf réglage contraire, ou si la version légère n'existe pas).
 * Un marqueur « .ok-<destination> » note chaque envoi confirmé : tout reprend après une coupure,
 * un plantage ou un redémarrage.
 */
class Uploader(private val context: Context, private val root: File, private val settings: Settings, private val scope: CoroutineScope) {
    private val wakes = HashMap<String, Channel<Unit>>()
    private val jobs = HashMap<String, Job>()

    @Synchronized
    fun start() {
        for (d in Destination.configured(settings)) {
            if (jobs[d.id]?.isActive == true) continue
            val ch = Channel<Unit>(Channel.CONFLATED).also { wakes[d.id] = it }
            jobs[d.id] = scope.launch(Dispatchers.IO) { loop(d, ch) }
        }
        scope.launch(Dispatchers.IO) { updateCounts() }
        if (!settings.storageConfigured) RecorderState.uploadError.value = "Aucun stockage configuré : les vidéos restent sur le téléphone."
    }

    @Synchronized fun poke() { wakes.values.forEach { it.trySend(Unit) }; scope.launch(Dispatchers.IO) { updateCounts() } }

    /** Chiffrement actif : seuls les fichiers déjà chiffrés (.age) peuvent partir. */
    private fun encrypting() = settings.ageRecipients.any { runCatching { Age.parseRecipient(it) }.isSuccess }

    private fun metered() = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    private suspend fun loop(first: Destination, wake: Channel<Unit>) {
        var backoff = 1_000L
        val id = first.id
        // Fichiers refusés définitivement par le serveur : mis de côté (1 min → 1 h) sans bloquer les autres.
        val skip = HashMap<String, Pair<Long, Long>>()
        while (scope.isActive) {
            // Relire les réglages à chaque tour : adresse, mot de passe ou certificat approuvé ont pu changer.
            val d = Destination.configured(settings).firstOrNull { it.id == id }
            if (d == null) { synchronized(this) { jobs.remove(id); wakes.remove(id) }; return }
            val now = System.currentTimeMillis()
            val pending = UploadPlan.pending(root, d.id, metered(), settings.fullOnMobile, encrypting(), live = RecorderState.currentSession.value)
                .filter { (skip[it.path]?.first ?: 0L) <= now }
            if (pending.isEmpty()) { withTimeoutOrNull(5_000) { wake.receive() }; continue }
            var networkError: Throwable? = null
            var skipped: String? = null
            for (f in pending.take(5)) { // on refait le plan souvent : un nouveau segment léger passe devant
                try {
                    val rel = f.relativeTo(root).invariantSeparatorsPath
                    d.ensureDir("${WebDavClient.ROOT}/${rel.substringBeforeLast('/')}")
                    val before = UploadPlan.stamp(f)  // le manifeste peut être réécrit pendant l'envoi
                    d.put("${WebDavClient.ROOT}/$rel", f)
                    UploadPlan.markDone(f, d.id, before)
                    skip.remove(f.path)
                    if (f.name.endsWith(".mp4") || f.name.endsWith(".age")) RecorderState.uploaded.value += 1
                    cleanup(f)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: HttpException) {
                    if (!e.permanent) { networkError = e; break }
                    val delayMs = ((skip[f.path]?.second ?: 30_000L) * 2).coerceAtMost(3_600_000L)
                    skip[f.path] = (now + delayMs) to delayMs
                    skipped = "${d.label} : ${f.name} refusé par le serveur (HTTP ${e.code}) ; nouvel essai dans ${delayMs / 60_000} min, les autres fichiers continuent."
                } catch (e: Throwable) { // réseau, ou même OutOfMemoryError : jamais de plantage de toute la file
                    networkError = e; break
                }
            }
            if (networkError == null) {
                backoff = 1_000L
                RecorderState.uploadError.value = skipped
                updateCounts()
            } else {
                val hint = if (Net.isTailscaleHost(d.host) && !Net.vpnActive(context)) " Tailscale n'est pas connecté sur ce téléphone : ouvrez l'app Tailscale." else ""
                RecorderState.uploadError.value = "${d.label} : envoi en attente (${networkError.message}).$hint Nouvel essai automatique."
                withTimeoutOrNull(backoff) { wake.receive() }
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        }
    }

    /** Suppression locale seulement quand TOUTES les destinations ont confirmé (réglage). */
    private fun cleanup(f: File) {
        if (!settings.deleteAfterUpload || !(f.name.endsWith(".mp4") || f.name.endsWith(".age"))) return
        val ids = Destination.configured(settings).map { it.id }
        if (ids.isEmpty() || !ids.all { File(f.parentFile, f.name + ".ok-" + it).exists() }) return
        f.delete()
        // Fichier complet confirmé partout : les morceaux locaux de cette prise ne servent plus.
        if (f.parentFile?.parentFile == root) listOf(RecorderService.SEG_DIR, RecorderService.LIGHT_DIR)
            .forEach { d -> File(f.parentFile, d).listFiles().orEmpty().filter { it.name.endsWith(".mp4") || it.name.endsWith(".age") }.forEach { it.delete() } }
    }

    private fun updateCounts() {
        val ids = Destination.configured(settings).map { it.id }.ifEmpty { listOf("none") }
        RecorderState.pending.value = ids.maxOf { id ->
            UploadPlan.pending(root, id, metered = false, fullOnMobile = true, encrypt = encrypting()).count { !it.name.endsWith(".json") }
        }
        RecorderState.waitingWifi.value = metered() && !settings.fullOnMobile &&
            ids.any { id -> UploadPlan.pending(root, id, metered = true, fullOnMobile = false, encrypt = encrypting()).size <
                UploadPlan.pending(root, id, metered = false, fullOnMobile = true, encrypt = encrypting()).size }
    }

    suspend fun drainThenIdle(onEmpty: () -> Unit) {
        while (true) {
            val ids = Destination.configured(settings).map { it.id }
            // Tout compte, y compris ce qui attend le Wi-Fi : le service reste là et envoie dès le retour du Wi-Fi.
            val left = ids.sumOf { UploadPlan.pending(root, it, metered = false, fullOnMobile = true, encrypt = encrypting()).size }
            if (ids.isEmpty() || left == 0) break
            delay(3_000)
        }
        onEmpty()
    }
}

/**
 * Plan d'envoi : fonctions pures sur le système de fichiers (testées sur JVM).
 *
 * Organisation d'une prise : <prise>/<prise>.mp4[.age] (fichier complet, créé à l'arrêt),
 * <prise>/morceaux/ (pleine qualité, envoyés pendant la prise), <prise>/version-legere/,
 * et les manifestes. Ordre : version légère, manifestes, morceaux, puis fichier complet.
 * Une fois le fichier complet CONFIRMÉ par une destination, ce qui reste de la prise devient
 * inutile pour elle et n'est plus envoyé. Avant cette confirmation, les morceaux font foi.
 */
object UploadPlan {
    private fun isMedia(f: File, encrypt: Boolean) = (f.name.endsWith(".mp4.age") || (!encrypt && f.name.endsWith(".mp4"))) && f.isFile
    fun stamp(f: File) = "${f.lastModified()}:${f.length()}"
    private fun done(f: File, id: String) = File(f.parentFile, f.name + ".ok-" + id).exists()
    /** Manifeste à (re)envoyer ; pendant la prise en cours ([throttle]), au plus toutes les 30 s pour économiser les données. */
    private fun manifestDirty(m: File, id: String, throttle: Boolean = false) =
        m.exists() && File(m.parentFile, m.name + ".ok-" + id).let { ok ->
            !ok.exists() || (ok.readText() != stamp(m) && (!throttle || System.currentTimeMillis() - ok.lastModified() > 30_000))
        }
    private fun media(dir: File, encrypt: Boolean) = dir.listFiles().orEmpty().filter { isMedia(it, encrypt) }.sortedBy { it.name }

    fun markDone(f: File, id: String, before: String) =
        File(f.parentFile, f.name + ".ok-" + id).writeText(if (f.name.endsWith(".json") || f.name.endsWith(".tsr")) before else "")

    fun pending(root: File, id: String, metered: Boolean, fullOnMobile: Boolean, encrypt: Boolean = false, live: String? = null): List<File> {
        val sessions = root.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
        val light = ArrayList<File>(); val meta = ArrayList<File>(); val whole = ArrayList<File>(); val full = ArrayList<File>()
        for (s in sessions) {
            val lightDir = File(s, RecorderService.LIGHT_DIR).takeIf { it.exists() } ?: File(s, "light") // "light" : versions 0.2.0 à 0.2.3
            // morceaux/ (caméra principale) et morceaux-avant/ (double caméra)
            val segDirs = s.listFiles { f -> f.isDirectory && f.name.startsWith(RecorderService.SEG_DIR) }.orEmpty().sortedBy { it.name }
            val lightFiles = media(lightDir, encrypt)
            val complete = media(s, encrypt)
            val completeDone = complete.isNotEmpty() && complete.all { done(it, id) }
            for (dir in listOf(s, lightDir)) {
                dir.listFiles { f -> f.name.startsWith("manifest") && (f.name.endsWith(".json") || f.name.endsWith(".tsr")) && f.isFile }
                    .orEmpty().sortedBy { it.name }.filter { manifestDirty(it, id, throttle = s.name == live) }.forEach { meta += it }
            }
            if (completeDone) continue
            light += lightFiles.filter { !done(it, id) }
            // Les gros fichiers attendent le Wi-Fi seulement si une version légère a été produite pour cette prise
            // (on regarde le dossier, pas les fichiers : ils peuvent avoir été supprimés après envoi).
            val holdBig = metered && !fullOnMobile && lightDir.isDirectory && File(lightDir, "manifest.json").exists()
            if (holdBig) continue
            segDirs.forEach { d -> full += media(d, encrypt).filter { !done(it, id) } }
            whole += complete.filter { !done(it, id) }
        }
        return light + meta + full + whole
    }
}
