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
    /** Morceaux retirés du téléphone avant d'avoir été reçus, par destination. */
    val lost: Map<String, Int>,
    val localBytes: Long,
    /** Vidéo complète lisible sur le téléphone (non chiffrée), s'il y en a une. */
    val playable: File?,
    /** Faux arrêt : ce que cette ligne fait passer pour une prise terminée, et ses morceaux. */
    val fake: RecorderState.Fake? = null, val playPieces: List<File> = emptyList(),
) {
    val name: String get() = dir.name
    /** Prise vide : la caméra n'a jamais démarré. Rien à mettre à l'abri, et surtout rien qui le soit. */
    val empty get() = finished && segments == 0 && durationMs == 0L && localBytes == 0L
    val safeEverywhere get() = !empty && pending.isNotEmpty() && pending.values.all { it == 0 } && lost.values.all { it == 0 }

    /** Comme si ses vidéos venaient d'être retirées du téléphone (écran seulement : rien n'est effacé). */
    fun asRemoved(missing: Map<String, Int>) = copy(localBytes = 0, playable = null, lost = missing, pending = pending.mapValues { 0 })

    /** Ce que chaque destination n'aurait jamais reçu si les vidéos de cette ligne étaient retirées maintenant. */
    fun missingIfRemoved() = pending.keys.associateWith { UploadPlan.wouldLose(dir, it) { f -> fake == null || number(f) in fake.from + 1..fake.to } }

    companion object {
        /** Copies de lecture (dossier temporaire de l'app). */
        const val PLAY_DIR = "lecture"
        private val NUMBER = Regex("^seg_(\\d{6})\\.mp4(\\.age)?$")
        private fun number(f: File) = NUMBER.find(f.name)?.groupValues?.get(1)?.toInt() ?: 0
        private fun pieces(dir: File, from: Int, to: Int) = File(dir, RecorderService.SEG_DIR).listFiles().orEmpty().filter { number(it) in from + 1..to }.sortedBy { it.name }

        /**
         * La prise en cours, telle que l'historique doit la montrer après un faux arrêt : terminée à l'heure du code de contrainte, puis se vidant vers
         * les destinations comme les autres. Si « Filmer » a été touché depuis ([liveSince]), la suite apparaît comme une nouvelle prise en cours.
         */
        fun disguised(root: File, real: SessionSummary, fakes: List<RecorderState.Fake>, destinations: List<String>, assembling: Set<String>, timestamped: Boolean, liveSince: Long?, counted: Int): List<SessionSummary> {
            val waiting = plans(root, destinations, assembling)
            fun part(from: Int, to: Int, start: Long, ms: Long, live: Boolean): SessionSummary {
                val hd = pieces(real.dir, from, to); val light = File(real.dir, RecorderService.LIGHT_DIR).listFiles().orEmpty().filter { number(it) in from + 1..to }
                val clear = hd.isNotEmpty() && (hd + light).all { it.name.endsWith(".mp4") }
                return real.copy(startedAt = Date(start), durationMs = ms, segments = if (live) hd.size else to - from, finished = !live, timestamped = timestamped && !live,
                    encrypted = hd.any { it.name.endsWith(".age") } || !clear && real.encrypted,
                    pending = waiting.mapValues { (_, l) -> l.count { it.startsWith(real.dir) && number(it) in from + 1..to } }, lost = destinations.associateWith { 0 },
                    // Après un vrai arrêt, le fichier complet s'ajoute aux morceaux.
                    localBytes = hd.sumOf { it.length() } * (if (live) 1 else 2) + light.sumOf { it.length() },
                    playable = if (!live && clear && hd.size == to - from) File(real.dir, real.name + ".mp4") else null, playPieces = hd)
            }
            val done = fakes.map { f -> part(f.from, f.to, f.startedAt, f.endedAt - f.startedAt, live = false).let { if (f.removed != null) it.asRemoved(f.removed) else it }.copy(fake = f) }.reversed()
            return if (liveSince == null) done else listOf(part(counted, Int.MAX_VALUE, liveSince, System.currentTimeMillis() - liveSince, live = true)) + done
        }

        /** Beaucoup de lecteurs affichent le nom du fichier : sous un faux arrêt, il doit avoir la même forme que celui d'une prise vraiment terminée. */
        internal fun nameToPlay(s: SessionSummary): String {
            val date = NAME_FORMAT.format(s.startedAt!!); val a = RecorderService.NAME_END
            val end = ProofChain.digest("${s.name}|$date".toByteArray()).take(8).map { a[(it.toInt() and 255) % a.length] }.joinToString("")
            return (if (s.name.startsWith(date)) s.name else "${date}_$end") + ".mp4"
        }

        /** Vidéo à lire : le fichier complet, ou, pour une prise encore en cours sous un faux arrêt, ses morceaux recollés dans le dossier temporaire. */
        fun videoToPlay(s: SessionSummary, cache: File): File? {
            if (s.fake == null) return s.playable
            val out = File(File(cache, PLAY_DIR).apply { mkdirs() }, nameToPlay(s))
            if (out.isFile) return out
            if (cache.usableSpace < s.localBytes + 700L * 1024 * 1024) return null
            return Mp4Join.join(s.playPieces.map { Mp4Join.Piece(it) }, out).firstOrNull()?.file
        }

        private val NAME_FORMAT = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT)
        private fun isMedia(f: File) = f.isFile && (f.name.endsWith(".mp4") || f.name.endsWith(".mp4.age"))

        fun of(root: File, dir: File, destinations: List<String>, busy: Set<String> = emptySet(), assembling: Set<String> = emptySet()): SessionSummary =
            of(dir, plans(root, destinations, assembling), busy, assembling)

        /**
         * Plan d'envoi calculé UNE fois par destination, pour toutes les prises. Toute vidéo compte, chiffrée ou non : une vidéo en clair
         * qui attend d'être chiffrée n'est PAS à l'abri, et ne doit jamais être présentée comme telle.
         */
        private fun plans(root: File, destinations: List<String>, assembling: Set<String>) = destinations.associateWith { id ->
            UploadPlan.pending(root, id, metered = false, fullOnMobile = true, encrypt = false, assembling = id in assembling)
                .filter { !it.name.endsWith(".json") && !it.name.endsWith(".tsr") }
        }

        private fun of(dir: File, plans: Map<String, List<File>>, busy: Set<String>, assembling: Set<String>): SessionSummary {
            val manifest = File(dir, "manifest.json")
            val json = runCatching { JSONObject(manifest.readText()) }.getOrNull()
            val segs = json?.optJSONArray("segments")
            val complete = json?.optJSONArray("complete")
            val segMs = (0 until (segs?.length() ?: 0)).sumOf { segs!!.getJSONObject(it).optLong("durationMs") }
            val completeMs = (0 until (complete?.length() ?: 0)).sumOf { complete!!.getJSONObject(it).optLong("durationMs") }
            val all = dir.walkTopDown().filter(::isMedia).toList()
            val pending = plans.mapValues { (_, l) -> l.count { it.startsWith(dir) } }
            val listed = listOf(manifest, File(dir, "manifest-avant.json")).flatMap { m ->
                val a = (if (m == manifest) json else runCatching { JSONObject(m.readText()) }.getOrNull())?.optJSONArray("segments")
                (0 until (a?.length() ?: 0)).mapNotNull { a!!.getJSONObject(it).optString("file").ifEmpty { null } }
            }
            val lost = plans.keys.associateWith { UploadPlan.lost(dir, it, listed, it in assembling) }
            // En cours de finalisation : fichier complet ou chiffrement pas encore terminé.
            val finalizing = dir.listFiles().orEmpty().any { it.name.startsWith(".video-complete") }
            return SessionSummary(
                dir = dir,
                startedAt = runCatching { NAME_FORMAT.parse(dir.name) }.getOrNull(),
                durationMs = if (completeMs > 0) completeMs else segMs,
                segments = segs?.length() ?: 0,
                dual = File(dir, "manifest-avant.json").exists(),
                // Une seule vidéo encore en clair suffit : ne pas prétendre que la prise est illisible pour un voleur.
                encrypted = all.none { it.name.endsWith(".mp4") } && (all.any { it.name.endsWith(".age") } || json?.optString("encrypted")?.startsWith("age") == true),
                timestamped = File(dir, "manifest.tsr").exists(),
                finished = dir.name !in busy && !finalizing,
                pending = pending,
                lost = lost,
                localBytes = all.sumOf { it.length() },
                playable = dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".mp4") }.minByOrNull { it.name },
            )
        }

        fun all(root: File, destinations: List<String>, busy: Set<String> = emptySet(), assembling: Set<String> = emptySet()): List<SessionSummary> {
            val plans = plans(root, destinations, assembling)
            return root.listFiles { f -> f.isDirectory }.orEmpty().sortedByDescending { it.name }.map { of(it, plans, busy, assembling) }
        }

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
