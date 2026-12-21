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
        updateCounts()
        if (!settings.storageConfigured) RecorderState.uploadError.value = "Aucun stockage configuré : les vidéos restent sur le téléphone."
    }

    @Synchronized fun poke() { wakes.values.forEach { it.trySend(Unit) }; updateCounts() }

    private fun metered() = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    private suspend fun loop(first: Destination, wake: Channel<Unit>) {
        var backoff = 1_000L
        val id = first.id
        while (scope.isActive) {
            // Relire les réglages à chaque tour : adresse, mot de passe ou certificat approuvé ont pu changer.
            val d = Destination.configured(settings).firstOrNull { it.id == id }
            if (d == null) { synchronized(this) { jobs.remove(id); wakes.remove(id) }; return }
            val pending = UploadPlan.pending(root, d.id, metered(), settings.fullOnMobile)
            if (pending.isEmpty()) { withTimeoutOrNull(5_000) { wake.receive() }; continue }
            try {
                for (f in pending.take(5)) { // on refait le plan souvent : un nouveau segment léger passe devant
                    val rel = f.relativeTo(root).invariantSeparatorsPath
                    d.ensureDir("${WebDavClient.ROOT}/${rel.substringBeforeLast('/')}")
                    val before = UploadPlan.stamp(f)  // le manifeste peut être réécrit pendant l'envoi
                    d.put("${WebDavClient.ROOT}/$rel", f)
                    UploadPlan.markDone(f, d.id, before)
                    if (f.name.endsWith(".mp4") || f.name.endsWith(".age")) RecorderState.uploaded.value += 1
                    cleanup(f)
                    backoff = 1_000L
                }
                RecorderState.uploadError.value = null
                updateCounts()
            } catch (e: Exception) {
                RecorderState.uploadError.value = "${d.label} : envoi en attente (${e.message}). Nouvel essai automatique."
                withTimeoutOrNull(backoff) { wake.receive() }
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        }
    }

    /** Suppression locale seulement quand TOUTES les destinations ont confirmé (réglage). */
    private fun cleanup(f: File) {
        if (!settings.deleteAfterUpload || f.name == "manifest.json") return
        val ids = Destination.configured(settings).map { it.id }
        if (ids.isNotEmpty() && ids.all { File(f.parentFile, f.name + ".ok-" + it).exists() }) f.delete()
    }

    private fun updateCounts() {
        val ids = Destination.configured(settings).map { it.id }.ifEmpty { listOf("none") }
        RecorderState.pending.value = ids.maxOf { id ->
            UploadPlan.pending(root, id, metered = false, fullOnMobile = true).count { !it.name.endsWith(".json") }
        }
        RecorderState.waitingWifi.value = metered() && !settings.fullOnMobile &&
            ids.any { id -> UploadPlan.pending(root, id, metered = true, fullOnMobile = false).size <
                UploadPlan.pending(root, id, metered = false, fullOnMobile = true).size }
    }

    suspend fun drainThenIdle(onEmpty: () -> Unit) {
        while (true) {
            val ids = Destination.configured(settings).map { it.id }
            val left = ids.sumOf { UploadPlan.pending(root, it, metered(), settings.fullOnMobile).size }
            if (ids.isEmpty() || left == 0) break
            delay(3_000)
        }
        onEmpty()
    }
}

/** Plan d'envoi : fonctions pures sur le système de fichiers (testées sur JVM). */
object UploadPlan {
    private fun isMedia(f: File) = f.isFile && (f.name.endsWith(".mp4") || f.name.endsWith(".mp4.age"))
    fun stamp(f: File) = "${f.lastModified()}:${f.length()}"
    private fun done(f: File, id: String) = File(f.parentFile, f.name + ".ok-" + id).exists()
    private fun manifestDirty(m: File, id: String) =
        m.exists() && File(m.parentFile, m.name + ".ok-" + id).let { !it.exists() || it.readText() != stamp(m) }

    fun markDone(f: File, id: String, before: String) =
        File(f.parentFile, f.name + ".ok-" + id).writeText(if (f.name.endsWith(".json") || f.name.endsWith(".tsr")) before else "")

    fun pending(root: File, id: String, metered: Boolean, fullOnMobile: Boolean): List<File> {
        val sessions = root.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
        val light = ArrayList<File>(); val meta = ArrayList<File>(); val full = ArrayList<File>()
        for (s in sessions) {
            val lightDir = File(s, "light")
            val lightFiles = lightDir.listFiles().orEmpty().filter(::isMedia)
            light += lightFiles.filter { !done(it, id) }.sortedBy { it.name }
            for (dir in listOf(s, lightDir)) {
                listOf("manifest.json", "manifest.tsr").map { File(dir, it) }.filter { manifestDirty(it, id) }.forEach { meta += it }
            }
            // La pleine qualité attend le Wi-Fi seulement si une version légère existe pour cette prise.
            val holdFull = metered && !fullOnMobile && lightFiles.isNotEmpty()
            if (!holdFull) full += s.listFiles().orEmpty().filter { isMedia(it) && !done(it, id) }.sortedBy { it.name }
        }
        return light + meta + full
    }
}
