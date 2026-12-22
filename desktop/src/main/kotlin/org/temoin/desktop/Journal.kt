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
    init {
        var n = 0
        runCatching { File(dir, Receiver.JOURNAL).takeIf { it.isFile }?.forEachLine { line ->
            val c = line.split('\t'); if (c.size < 5) return@forEachLine
            n++; arrived.putIfAbsent(c[1], n to c[3].removePrefix("sha256="))
            COUNT.find(c[4])?.let { listed.getOrPut(c[1]) { ArrayList() } += n to it.groupValues[1].toInt() }
            if (c[4].contains(Receiver.END_MARK)) ends.putIfAbsent(c[1], n)
        } }
    }
    val empty get() = arrived.isEmpty()
    /** Ordre d'arrivée du fichier [path] ; les fichiers copiés à la main passent après. */
    fun rank(path: String): Int = arrived[path]?.first ?: Int.MAX_VALUE
    fun sha(path: String): String? = arrived[path]?.second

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
        fun read(f: File): JSONObject? = runCatching {
            if (!f.isFile || f.length() > MAX_BYTES) return null
            val m = Manifests(); f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; if (!m.accept(b, n)) return null } }
            JSONObject(f.readText())
        }.getOrNull()
    }
}
