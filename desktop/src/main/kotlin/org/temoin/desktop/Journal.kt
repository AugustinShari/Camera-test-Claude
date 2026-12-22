package org.temoin.desktop

import org.json.JSONObject
import java.io.File

/**
 * Ce que le récepteur a noté à l'arrivée de chaque fichier. Il départage un morceau et un manifeste qui se contredisent :
 * un téléphone saisi ne peut mentir qu'après coup, donc le premier arrivé fait foi. Vide pour un dossier copié à la main.
 */
internal class Journal(dir: File) {
    private val arrived = HashMap<String, Pair<Int, String>>()
    private val listed = HashMap<String, ArrayList<Pair<Int, Int>>>()
    private val ends = HashMap<String, Int>()
    private val all = HashMap<String, HashSet<String>>()
    private val times = HashMap<String, String>()
    init {
        var n = 0
        runCatching { File(dir, Receiver.JOURNAL).takeIf { it.isFile }?.forEachLine { line ->
            val c = line.split('\t'); if (c.size < 5) return@forEachLine
            n++; val sha = c[3].removePrefix("sha256="); arrived.putIfAbsent(c[1], n to sha); times.putIfAbsent(c[1], c[0]); all.getOrPut(c[1]) { HashSet() } += sha
            COUNT.find(c[4])?.let { listed.getOrPut(c[1]) { ArrayList() } += n to it.groupValues[1].toInt() }
            if (c[4].contains(Receiver.END_MARK)) ends.putIfAbsent(c[1], n)
        } }
    }
    val empty get() = arrived.isEmpty()
    /** Ordre d'arrivée du fichier [path] ; les fichiers copiés à la main passent après. */
    fun rank(path: String): Int = arrived[path]?.first ?: Int.MAX_VALUE
    fun sha(path: String): String? = arrived[path]?.second
    /** Empreintes de toutes les versions acceptées sous ce nom (un manifeste s'allonge pendant la prise). */
    fun noted(path: String): Set<String> = all[path].orEmpty()
    /** Vrai si un manifeste de [count] morceaux, terminé ou non, va plus loin que tout ce qui a été noté : sa ligne a pu se perdre, il n'a pas été raccourci. */
    fun beyond(path: String, count: Int, ended: Boolean) = count > (listed[path]?.maxOf { it.second } ?: 0) || count == listed[path]?.maxOf { it.second } && ended && path !in ends
    /** Heure d'arrivée, notée par cet ordinateur. */
    fun span(): Pair<java.time.OffsetDateTime, java.time.OffsetDateTime>? = times.keys.mapNotNull(::time).let { l -> if (l.isEmpty()) null else l.min() to l.max() }
    fun time(path: String): java.time.OffsetDateTime? = times[path]?.let { runCatching { java.time.OffsetDateTime.parse(it) }.getOrNull() }

    /** Empreinte à l'arrivée du morceau [path], s'il est arrivé avant le premier manifeste qui l'annonce ([i]e de la liste). */
    fun arrivedBeforeAnnounced(path: String, manifest: String, i: Int): String? {
        val (at, sha) = arrived[path] ?: return null
        val announced = listed[manifest]?.firstOrNull { it.second > i }?.first ?: return null
        return sha.takeIf { at < announced }
    }
    fun arrivedBeforeEnd(path: String, manifest: String): Boolean { val at = arrived[path]?.first ?: return false; return at < (ends[manifest] ?: return false) }
    /** Arrivé alors que la prise était déjà annoncée comme terminée. */
    fun arrivedAfterEnd(path: String): Boolean { val at = arrived[path]?.first ?: return false; return at > (ends[MAIN] ?: return false) }
    /** Rien de ce qui commence par [prefixes] n'était arrivé quand la prise s'est terminée : l'app, elle, annonce la caméra avant dès le début. */
    fun unknownAtTheEnd(vararg prefixes: String): Boolean {
        val end = ends[MAIN] ?: return false
        return arrived.none { (path, a) -> a.first < end && prefixes.any { path.startsWith(it) } }
    }

    companion object {
        const val MAIN = "manifest.json"
        private val COUNT = Regex("\\((\\d+) morceaux inscrits")
    }
}

/**
 * Lecture prudente d'un manifeste : un faux, fait de millions d'éléments vides, remplirait la mémoire et arrêterait la réception.
 * Une prise de 24 h (environ 45 000 morceaux) reste très en dessous de ces limites.
 */
internal class Manifests {
    private var objects = 0; private var items = 0
    /** Compte la structure au fil de la réception ; faux dès qu'elle dépasse ce qu'un vrai manifeste peut contenir. */
    fun accept(b: ByteArray, n: Int): Boolean {
        for (i in 0 until n) when (b[i].toInt()) { '{'.code, '['.code -> objects++; ','.code -> items++ }
        return objects <= 100_000 && items <= 1_000_000
    }
    companion object {
        const val MAX_BYTES = 40L * 1024 * 1024
        private val PIECE = Regex("seg_\\d{6}\\.mp4"); private val WHOLE = Regex("[^/\\\\]+\\.mp4"); private val HASH = Regex("[0-9a-f]{64}")

        /**
         * Vrai si ce manifeste est cohérent : empreintes enchaînées sans rupture, et uniquement des morceaux du dossier qui est le sien ([prefix] :
         * « morceaux/ »…). Sans cette règle, un téléphone saisi ferait contrôler d'autres fichiers que ceux de la vidéo, ou rendrait tout rapport impossible.
         */
        fun sound(j: JSONObject, prefix: String): Boolean = runCatching {
            val segs = j.getJSONArray("segments"); val seen = HashSet<String>(); val md = java.security.MessageDigest.getInstance("SHA-256"); var chain = ByteArray(32)
            for (i in 0 until segs.length()) {
                val s = segs.getJSONObject(i); val file = s.getString("file"); val sha = s.getString("sha256")
                if (!isPiece(file, prefix) || !HASH.matches(sha) || !seen.add(file)) return false
                md.update(chain); md.update(ByteArray(32) { sha.substring(it * 2, it * 2 + 2).toInt(16).toByte() }); chain = md.digest()
                if (chain.joinToString("") { "%02x".format(it) } != s.getString("chain")) return false
            }
            val whole = j.optJSONArray("complete")
            (0 until (whole?.length() ?: 0)).all { i -> whole!!.getJSONObject(i).let { WHOLE.matches(it.getString("file")) && HASH.matches(it.getString("sha256")) } }
        }.getOrDefault(false)

        /** Dossier des morceaux annoncés par ce manifeste, tel qu'il doit y être écrit ; null si l'app n'écrit jamais ce nom-là. */
        fun isPiece(rel: String, prefix: String) = rel.startsWith(prefix) && PIECE.matches(rel.substring(prefix.length))
        /**
         * Vidéo ajoutée ([track] : « avant » ou « light ») dont rien ne dit qu'elle fait partie de la prise. Le téléphone annonce les siennes dès le
         * premier morceau. Versions de l'app avant la 0.9.1 : seul l'ordre d'arrivée renseigne.
         */
        fun foreign(main: JSONObject?, journal: Journal, track: String, vararg prefixes: String): Boolean =
            main?.optJSONArray("tracks")?.let { t -> (0 until t.length()).none { t.optString(it) == track } } ?: journal.unknownAtTheEnd(*prefixes)
        fun lightDir(session: File) = if (File(session, "version-legere").isDirectory || !File(session, "light").isDirectory) "version-legere" else "light"
        fun prefix(dir: String, name: String): String? = when {
            dir == "version-legere" || dir == "light" -> if (name == "manifest.json") "" else null
            name == "manifest.json" -> "morceaux/"
            name == "manifest-avant.json" -> "morceaux-avant/"
            else -> null
        }
        fun read(f: File): JSONObject? = runCatching {
            if (!f.isFile || f.length() > MAX_BYTES) return null
            val m = Manifests(); f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; if (!m.accept(b, n)) return null } }
            JSONObject(f.readText())
        }.getOrNull()
        /** Le même, déjà lu : l'empreinte contrôlée est alors exactement celle de ce qui est analysé. */
        fun parse(b: ByteArray): JSONObject? = runCatching { if (Manifests().accept(b, b.size)) JSONObject(b.decodeToString()) else null }.getOrNull()
    }
}
