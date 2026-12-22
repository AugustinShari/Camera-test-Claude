package org.temoin

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Valeur de preuve (Q24) : chaque segment reçoit son empreinte SHA-256, et une empreinte
 * « chaînée » qui dépend de tous les segments précédents. Retirer, modifier ou réordonner
 * un segment casse la chaîne. À la fin, l'empreinte du fichier complet est ajoutée, puis
 * le manifeste entier est horodaté par une autorité tierce (RFC 3161).
 *
 * Le manifeste n'est pas réécrit à chaque morceau (il grossit) : chaque empreinte est aussitôt ajoutée à un petit carnet
 * (« .carnet »), relu si l'app ou le téléphone s'arrête brutalement. Les derniers morceaux, souvent les plus importants, y sont donc.
 */
class ProofChain(
    private val manifestDir: File,
    private val session: String,
    private val encrypted: Boolean,
    private val variant: String,
    manifestName: String = "manifest.json",
    /** Autres vidéos de la même prise (« avant », « light »), annoncées dès le premier morceau : arrivées plus tard, elles sont reconnues, et une fausse ne l'est pas. */
    private var tracks: List<String>? = null,
) {
    private val manifest = File(manifestDir, manifestName)
    private val segments = JSONArray()
    private val complete = JSONArray()
    private var finishedAtMs = 0L
    private var interrupted = false
    private val notebook = File(manifestDir, ".$manifestName.carnet")
    private var writtenAt = 0L
    private var chain = ByteArray(32)

    val manifestFile get() = manifest

    @Synchronized
    fun add(segment: File, startUs: Long, durationUs: Long): File {
        val h = sha256(segment)
        chain = MessageDigest.getInstance("SHA-256").run { update(chain); update(h); digest() }
        val entry = JSONObject().apply {
            put("file", segment.relativeTo(manifestDir).invariantSeparatorsPath)
            put("bytes", segment.length())
            put("startUs", startUs) // position exacte dans la prise, pour que l'ordinateur recolle son et image au plus juste
            put("durationMs", durationUs / 1000)
            put("sha256", h.hex())
            put("chain", chain.hex())
            put("closedAtMs", System.currentTimeMillis())
        }
        segments.put(entry)
        if (segments.length() == 1) tracks?.let { t -> runCatching { notebook.appendText(JSONObject().put("tracks", JSONArray(t)).toString() + "\n") } }
        runCatching { notebook.appendText(entry.toString() + "\n") }
        // Le manifeste est réécrit en entier : à chaque morceau au début, puis moins souvent quand il grossit (50 Ko/s au plus),
        // sinon une prise de 3 h écrirait des gigaoctets dans la mémoire du téléphone. finish() écrit toujours la version finale.
        return if (System.currentTimeMillis() - writtenAt >= manifest.length() / 50) write() else manifest
    }

    @Synchronized
    fun totalDurationMs(): Long = (0 until segments.length()).sumOf { segments.getJSONObject(it).optLong("durationMs") }

    /** Fichier unique de la prise entière (empreinte de la vidéo en clair). */
    @Synchronized
    fun addComplete(name: String, sha256: ByteArray, bytes: Long, durationMs: Long): File {
        complete.put(JSONObject().apply {
            put("file", name); put("bytes", bytes); put("durationMs", durationMs); put("sha256", sha256.hex())
            put("note", "même vidéo que la suite des segments, réunie en un seul fichier (une partie par changement de caméra)")
        })
        return write()
    }

    /** Prise terminée : plus aucun morceau ne sera ajouté. L'ordinateur sait alors s'il a tout reçu et peut assembler. */
    @Synchronized
    fun finish(): File { if (segments.length() == 0) return manifest; finishedAtMs = System.currentTimeMillis(); return write() }

    private fun write(): File {
        val doc = JSONObject().apply {
            put("app", "Témoin ${BuildConfig.VERSION_NAME}")
            put("session", session)
            put("variant", variant) // "full" (pleine qualité) ou "light" (version légère)
            put("encrypted", if (encrypted) "age v1 (X25519) — les empreintes portent sur la vidéo déchiffrée" else "non")
            put("algorithm", "chain_n = SHA-256(chain_{n-1} || SHA-256(segment_n)), chain_0 = 32 octets nuls")
            tracks?.let { put("tracks", JSONArray(it)) }
            put("segments", segments)
            if (complete.length() > 0) put("complete", complete)
            if (interrupted) put("interrupted", true) // coupée net : terminée après coup, au lancement suivant de l'app
            if (finishedAtMs > 0) put("finishedAtMs", finishedAtMs)
        }
        val tmp = File(manifestDir, manifest.name + ".part")
        // Forcé dans la mémoire du téléphone avant de remplacer le précédent : batterie vide à cet instant, il serait vide lui aussi.
        java.io.FileOutputStream(tmp).use { it.write(doc.toString(2).toByteArray()); runCatching { it.fd.sync() } }
        tmp.renameTo(manifest)
        writtenAt = System.currentTimeMillis()
        if (finishedAtMs > 0) notebook.delete()
        return manifest
    }

    /** Prise coupée net (batterie vide, app fermée par Android) : reprendre ce qui avait été noté. Faux s'il n'y a rien à terminer. */
    private fun resume(): Boolean {
        val old = runCatching { JSONObject(manifest.readText()) }.getOrNull()
        if (old?.has("finishedAtMs") == true) return false
        fun announced(j: JSONObject) { j.optJSONArray("tracks")?.let { a -> tracks = (0 until a.length()).map { a.getString(it) } } }
        old?.let(::announced)
        val seen = HashSet<String>()
        fun take(e: JSONObject) { if (seen.add(e.getString("file"))) segments.put(e) }
        old?.optJSONArray("segments")?.let { a -> for (i in 0 until a.length()) take(a.getJSONObject(i)) }
        old?.optJSONArray("complete")?.let { a -> for (i in 0 until a.length()) complete.put(a.getJSONObject(i)) }
        if (notebook.exists()) notebook.readLines().forEach { l -> runCatching { JSONObject(l) }.getOrNull()?.let { if (it.has("file")) take(it) else announced(it) } } // dernière ligne peut-être coupée
        if (segments.length() > 0) chain = segments.getJSONObject(segments.length() - 1).getString("chain").let { h -> ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
        return true
    }

    companion object {
        /**
         * Termine le manifeste d'une prise coupée net : morceaux notés dans le carnet, puis morceaux en clair fermés juste avant la coupure
         * (leur durée est lue par [durationMs]). L'ordinateur sait alors qu'il a tout reçu, et la prise peut être horodatée.
         */
        fun closeInterrupted(manifestDir: File, manifestName: String, session: String, variant: String, pieces: File, wasFinished: Boolean = false, durationMs: (File) -> Long): Boolean {
            if (!File(manifestDir, manifestName).exists() && !File(manifestDir, ".$manifestName.carnet").exists()) return false
            // Déjà horodaté : ce manifeste est définitif, même sans marque de fin (prises de la version 0.8.0). Y toucher rendrait l'horodatage
            // invalide, et une vidéo intacte passerait pour modifiée.
            if (File(manifestDir, manifestName.removeSuffix(".json") + ".tsr").exists()) return false
            val found = pieces.listFiles().orEmpty().filter { it.name.startsWith("seg_") && (it.name.endsWith(".mp4") || it.name.endsWith(".mp4.age")) }.sortedBy { it.name }
            val old = runCatching { JSONObject(File(manifestDir, manifestName).readText()).optString("encrypted") }.getOrDefault("non")
            val c = ProofChain(manifestDir, session, old.startsWith("age") || found.any { it.name.endsWith(".age") }, variant, manifestName)
            if (!c.resume()) return false
            val known = (0 until c.segments.length()).map { c.segments.getJSONObject(it).getString("file") }.toHashSet()
            for (f in found) {
                if (!f.name.endsWith(".mp4") || f.relativeTo(manifestDir).invariantSeparatorsPath in known) continue
                val d = durationMs(f); if (d <= 0) continue // illisible
                val last = c.segments.optJSONObject(c.segments.length() - 1)
                c.add(f, last?.let { it.optLong("startUs") + it.optLong("durationMs") * 1000 } ?: 0L, d * 1000)
            }
            c.interrupted = !wasFinished
            c.finish()
            return true
        }

        fun sha256(f: File): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
            return md.digest()
        }
        fun digest(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
        fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    }
}
