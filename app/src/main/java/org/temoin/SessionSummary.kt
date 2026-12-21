package org.temoin

import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Résumé d'une prise pour l'historique (fonctions pures sur les fichiers, testées sur JVM).
 * Fonctionne même quand les vidéos ont été retirées du téléphone : les manifestes et les marqueurs
 * d'envoi restent, ce qui suffit à savoir ce qui a été mis à l'abri.
 */
data class SessionSummary(
    val dir: File,
    val startedAt: Date?,
    val durationMs: Long,
    val segments: Int,
    val dual: Boolean,
    val encrypted: Boolean,
    val timestamped: Boolean,
    val finished: Boolean,
    /** Fichiers restant à envoyer, par destination (0 = tout est à l'abri pour cette destination). */
    val pending: Map<String, Int>,
    val localBytes: Long,
    /** Vidéo complète lisible sur le téléphone (non chiffrée), s'il y en a une. */
    val playable: File?,
) {
    val name: String get() = dir.name
    val safeEverywhere get() = pending.isNotEmpty() && pending.values.all { it == 0 }

    companion object {
        private val NAME_FORMAT = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT)
        private fun isMedia(f: File) = f.isFile && (f.name.endsWith(".mp4") || f.name.endsWith(".mp4.age"))

        fun of(root: File, dir: File, destinations: List<String>, encrypt: Boolean, recordingNow: String?): SessionSummary {
            val manifest = File(dir, "manifest.json")
            val json = runCatching { JSONObject(manifest.readText()) }.getOrNull()
            val segs = json?.optJSONArray("segments")
            val complete = json?.optJSONArray("complete")
            val segMs = (0 until (segs?.length() ?: 0)).sumOf { segs!!.getJSONObject(it).optLong("durationMs") }
            val completeMs = (0 until (complete?.length() ?: 0)).sumOf { complete!!.getJSONObject(it).optLong("durationMs") }
            val all = dir.walkTopDown().filter(::isMedia).toList()
            val pending = destinations.associateWith { id ->
                UploadPlan.pending(root, id, metered = false, fullOnMobile = true, encrypt = encrypt)
                    .count { it.startsWith(dir) && !it.name.endsWith(".json") && !it.name.endsWith(".tsr") }
            }
            return SessionSummary(
                dir = dir,
                startedAt = runCatching { NAME_FORMAT.parse(dir.name) }.getOrNull(),
                durationMs = if (completeMs > 0) completeMs else segMs,
                segments = segs?.length() ?: 0,
                dual = File(dir, "manifest-avant.json").exists(),
                encrypted = all.any { it.name.endsWith(".age") } || (json?.optString("encrypted")?.startsWith("age") == true),
                timestamped = File(dir, "manifest.tsr").exists(),
                finished = dir.name != recordingNow,
                pending = pending,
                localBytes = all.sumOf { it.length() },
                playable = dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".mp4") }.minByOrNull { it.name },
            )
        }

        fun all(root: File, destinations: List<String>, encrypt: Boolean, recordingNow: String?): List<SessionSummary> =
            root.listFiles { f -> f.isDirectory }.orEmpty().sortedByDescending { it.name }
                .map { of(root, it, destinations, encrypt, recordingNow) }

        /**
         * Retire du téléphone les vidéos de CETTE prise uniquement (fichiers .mp4 / .age de son dossier).
         * Les manifestes et marqueurs restent pour l'historique. Rien d'autre sur le téléphone n'est touché,
         * et rien n'est jamais supprimé sur les destinations.
         */
        fun deleteLocalVideos(s: SessionSummary): Int {
            var n = 0
            s.dir.walkTopDown().filter { isMedia(it) || it.name.endsWith(".part") }.forEach { if (it.delete()) n++ }
            return n
        }
    }
}
