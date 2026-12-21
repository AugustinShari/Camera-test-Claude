package org.temoin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * File d'envoi persistante (Q20A) : tout fichier terminé dans sessions/ est envoyé,
 * du plus ancien au plus récent, et réessayé indéfiniment jusqu'à confirmation du serveur.
 * Un marqueur « .ok » note chaque envoi réussi : après une coupure, un plantage ou un
 * redémarrage du téléphone, l'envoi reprend là où il s'était arrêté.
 */
class Uploader(private val root: File, private val settings: Settings, private val scope: CoroutineScope) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) { loop() }
    }

    fun poke() { wake.trySend(Unit) }

    private suspend fun loop() {
        var backoff = 1_000L
        while (true) {
            val pending = pendingFiles()
            RecorderState.pending.value = pending.count { it.name.endsWith(".mp4") }
            if (pending.isEmpty()) {
                RecorderState.uploadError.value = null
                withTimeoutOrNull(5_000) { wake.receive() }
                continue
            }
            if (!settings.storageConfigured) {
                RecorderState.uploadError.value = "Aucun stockage configuré : les vidéos restent sur le téléphone."
                withTimeoutOrNull(10_000) { wake.receive() }
                continue
            }
            val dav = WebDavClient(settings.webdavUrl, settings.webdavUser, settings.webdavPassword)
            try {
                for (f in pending) {
                    val session = f.parentFile!!.name
                    dav.ensureDir("${WebDavClient.ROOT}/$session")
                    val before = stamp(f) // le manifeste peut être réécrit pendant l'envoi
                    dav.put("${WebDavClient.ROOT}/$session/${f.name}", f)
                    markDone(f, before)
                    RecorderState.uploaded.value += if (f.name.endsWith(".mp4")) 1 else 0
                    RecorderState.uploadError.value = null
                    backoff = 1_000L
                }
            } catch (e: Exception) {
                RecorderState.uploadError.value = "Envoi en attente (${e.message}). Nouvel essai automatique."
                withTimeoutOrNull(backoff) { wake.receive() }
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        }
    }

    /** Segments vidéo d'abord (les plus anciens en premier), manifeste de chaque session ensuite. */
    fun pendingFiles(): List<File> {
        val sessions = root.listFiles { f -> f.isDirectory }?.sortedBy { it.name }.orEmpty()
        return sessions.flatMap { s ->
            val files = s.listFiles().orEmpty()
            val videos = files.filter { it.name.endsWith(".mp4") && !File(s, it.name + ".ok").exists() }.sortedBy { it.name }
            val manifest = File(s, "manifest.json")
            val manifestDirty = manifest.exists() && File(s, "manifest.json.ok").let { !it.exists() || it.readText() != stamp(manifest) }
            videos + listOfNotNull(manifest.takeIf { manifestDirty })
        }
    }

    private fun markDone(f: File, before: String) {
        val ok = File(f.parentFile, f.name + ".ok")
        ok.writeText(if (f.name == "manifest.json") before else "")
        if (settings.deleteAfterUpload && f.name.endsWith(".mp4")) f.delete().also { if (it) ok.writeText("supprimé localement après envoi") }
    }

    private fun stamp(f: File) = "${f.lastModified()}:${f.length()}"

    suspend fun drainThenIdle(onEmpty: () -> Unit) {
        while (pendingFiles().isNotEmpty()) delay(2_000)
        onEmpty()
    }
}
