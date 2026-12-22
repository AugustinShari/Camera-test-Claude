package org.temoin

import android.media.MediaMetadataRetriever
import java.io.File

/**
 * Entretien des prises terminées, au lancement du service, après un changement de réglages et avant chaque reprise d'envoi en arrière-plan :
 * terminer ce qu'un arrêt brutal a laissé en plan, chiffrer ce qui attend encore d'être envoyé en clair, demander les horodatages manquants.
 * La prise en cours et celles en finalisation ne sont jamais touchées.
 */
object Upkeep {
    fun recipients(s: Settings): List<ByteArray> = s.ageRecipients.mapNotNull { runCatching { Age.parseRecipient(it) }.getOrNull() }

    /** Chiffre une vidéo vers les clés publiques, puis efface la version en clair (Q23). Ses marques « reçu » suivent, pour ne pas l'envoyer deux fois. */
    fun seal(f: File, recipients: List<ByteArray>) {
        val part = File(f.path + ".age.part"); val out = File(f.path + ".age")
        try { Age.encryptFile(f, part, recipients) } catch (e: Exception) { part.delete(); throw e }
        UploadPlan.moveMarks(f, out)
        if (part.renameTo(out)) f.delete()
    }

    fun duration(f: File): Long = runCatching {
        MediaMetadataRetriever().use { r -> r.setDataSource(f.path); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L }
    }.getOrDefault(0L)

    private fun sessions(root: File) = root.listFiles { f -> f.isDirectory }.orEmpty().filter { it.name !in RecorderState.busy }.sortedByDescending { it.name }

    /** Tout l'entretien. Renvoie un message si une vidéo n'a pas pu être chiffrée : elle reste sur le téléphone et n'est pas envoyée. */
    fun run(root: File, settings: Settings, dests: List<Destination>): String? = run(root, recipients(settings), dests)

    @Synchronized
    fun run(root: File, keys: List<ByteArray>, dests: List<Destination>, durationMs: (File) -> Long = ::duration): String? {
        for (s in sessions(root)) {
            // Fichier complet ou chiffrement interrompu : inutilisable, les morceaux font foi.
            s.walkTopDown().filter { it.name.endsWith(".part") && (it.name.startsWith(".video-complete") || it.name.endsWith(".age.part")) }.toList().forEach { it.delete() }
            // Avant tout chiffrement : les empreintes portent sur les vidéos en clair.
            runCatching { closeInterrupted(s, durationMs) }
        }
        return if (keys.isEmpty()) null else sealLeftovers(root, keys, dests)
    }

    private fun closeInterrupted(s: File, durationMs: (File) -> Long) {
        val light = File(s, RecorderService.LIGHT_DIR); val main = File(s, "manifest.json")
        // Le fichier complet n'est inscrit qu'une fois la prise arrêtée normalement (la version 0.8.0 ne notait rien d'autre).
        val ended = main.exists() && runCatching { org.json.JSONObject(main.readText()).has("complete") }.getOrDefault(false)
        ProofChain.closeInterrupted(s, "manifest.json", s.name, "full", File(s, RecorderService.SEG_DIR), ended, durationMs)
        ProofChain.closeInterrupted(s, "manifest-avant.json", s.name, "avant", File(s, RecorderService.SEG_FRONT_DIR), ended, durationMs)
        ProofChain.closeInterrupted(light, "manifest.json", s.name, "light", light, ended, durationMs)
    }

    /**
     * Chiffrement activé : plus aucune vidéo Témoin ne reste lisible sur le téléphone, y compris celles filmées avant. D'abord celles qui
     * attendent d'être envoyées, puis les autres. Les fichiers complets (parfois plusieurs Go) attendent la fin de la prise en cours, et la
     * place nécessaire : le téléphone ne doit jamais se remplir pendant qu'il filme.
     */
    private fun sealLeftovers(root: File, keys: List<ByteArray>, dests: List<Destination>): String? {
        val waiting = dests.flatMap { UploadPlan.pending(root, it.id, metered = false, fullOnMobile = true, encrypt = false, assembling = it.assembles) }
        val others = sessions(root).flatMap { s -> s.walkTopDown().filter { it.isFile && !it.name.startsWith(".") } }
        var error: String? = null
        val unsent = waiting.toHashSet(); fun state(f: File) = "elle reste lisible sur ce téléphone" + if (f in unsent) " et n'est pas envoyée." else "."
        for (f in (waiting + others).filter { it.name.endsWith(".mp4") }.distinct()) {
            val session = generateSequence(f) { it.parentFile }.first { it.parentFile == root }
            if (session.name in RecorderState.busy || !f.exists() || f.parentFile == session && RecorderState.currentSession.value != null) continue
            if (root.usableSpace < f.length() + 700L * 1024 * 1024) { error = "Une vidéo n'a pas pu être chiffrée (téléphone presque plein) : ${state(f)} Libérez de la place."; continue }
            runCatching { seal(f, keys) }.onFailure { error = "Une vidéo n'a pas pu être chiffrée (${it.message}) : ${state(f)}" }
        }
        return error
    }

    private fun unstamped(sessions: List<File>) = sessions.asSequence().flatMap { s -> listOf(File(s, "manifest.json"), File(s, "manifest-avant.json"), File(s, "${RecorderService.LIGHT_DIR}/manifest.json")) }
        .filter { m -> m.exists() && !File(m.parentFile, m.nameWithoutExtension + ".tsr").exists() && "\"finishedAtMs\"" in m.readText() }

    /** Un horodatage manque encore à une prise récente : le redemander en arrière-plan, sans attendre que l'app soit rouverte. */
    fun stampsWanted(root: File, tsaUrl: String): Boolean =
        tsaUrl.startsWith("http") && unstamped(sessions(root).filter { System.currentTimeMillis() - it.lastModified() < 7 * 86_400_000L }).any()

    /** Demande l'horodatage certifié des prises qui n'ont pas pu l'obtenir (pas de réseau, app coupée). Renvoie le nombre obtenu. */
    @Synchronized
    fun stampMissing(root: File, tsaUrl: String): Int {
        var n = 0
        for (m in unstamped(sessions(root))) {
            if (n >= 20 || runCatching { TimeStamp.stampFile(tsaUrl, m) }.isFailure) return n // autorité injoignable : au prochain passage
            n++
        }
        return n
    }
}
