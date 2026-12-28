package org.temoin.contrat

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** Un morceau inscrit : son nom de fichier et sa place dans la prise. */
data class Listed(val name: String, val startUs: Long, val durationUs: Long) {
    val endUs get() = startUs + durationUs
}

/**
 * La liste des morceaux d'une prise, ou de sa copie légère (docs/ECHANGE.md, partie 4). Chaque morceau y a son
 * empreinte, et une empreinte enchaînée qui dépend de tous les précédents : en retirer un, le modifier ou le déplacer
 * se voit.
 *
 * Elle grossit : le fichier entier n'est pas réécrit à chaque morceau, mais chaque ligne est aussitôt ajoutée à un
 * petit carnet, relu si le téléphone s'éteint d'un coup.
 */
class Manifest private constructor(
    private val dir: File,
    private var app: String,
    private val journal: Journal,
    private val now: () -> Long,
) {
    /** La copie légère a sa propre liste, à côté de ses morceaux. */
    private val light = dir.name == Names.LIGHT_DIR
    private val take = if (light) dir.parentFile!!.name else dir.name
    private val prefix = if (light) "" else "${Names.PIECES_DIR}/"

    /** Une copie légère accompagne cette prise : dit dès le début, sinon l'ordinateur la mettrait à part. */
    private var announced = !light && File(dir, Names.LIGHT_DIR).isDirectory
    private val file = File(dir, NAME)
    private val notebook = File(dir, NOTEBOOK)
    private val entries = JSONArray()
    private val listed = ArrayList<Listed>()
    private var chain = ByteArray(32)
    private var writtenAt = 0L
    private var interrupted = false
    private var finishedAt = 0L

    val finished get() = synchronized(this) { finishedAt > 0 }

    /** Morceaux inscrits, dans l'ordre. */
    fun pieces(): List<Listed> = synchronized(this) { listed.toList() }

    /**
     * Inscrit un morceau terminé. Lit le fichier en entier : ne pas appeler sur le fil de l'encodeur. Morceau et carnet
     * sont forcés sur le disque avant de partir : téléphone éteint d'un coup, il n'oublie rien de ce qui est parti.
     */
    @Synchronized
    fun add(piece: File, startUs: Long, durationUs: Long) {
        check(finishedAt == 0L) { "liste déjà finie" }
        val sha = sha256(piece)
        chain = MessageDigest.getInstance("SHA-256").run {
            update(chain)
            digest(sha)
        }
        val entry = JSONObject().put("file", prefix + piece.name).put("bytes", piece.length())
            .put("startUs", startUs).put("durationMs", durationUs / 1000).put("sha256", sha.hex())
            .put("chain", chain.hex()).put("closedAtMs", now())
        enter(entry)
        try {
            sync(piece)
            FileOutputStream(notebook, true).use {
                it.write("$entry\n".toByteArray())
                it.fd.sync()
            }
        } catch (e: IOException) { // mémoire pleine : le morceau, lui, est là, et sera retrouvé dans son dossier
            journal.note("liste", "carnet non écrit", e)
        }
        // 50 ko par seconde au plus : une prise de trois heures écrirait sinon des gigaoctets dans la mémoire.
        if (now() - writtenAt >= file.length() / 50) write()
    }

    /** Plus aucun morceau ne s'ajoutera : l'ordinateur saura s'il a tout reçu. */
    @Synchronized
    fun finish(cut: Boolean = false) {
        if (finishedAt > 0) return
        interrupted = cut
        finishedAt = now()
        if (write()) notebook.delete()
    }

    /** Le contenu à envoyer, d'un seul tenant. [open] : comme pendant la prise, sans dire qu'elle est finie. */
    @Synchronized
    fun bytes(open: Boolean = false): ByteArray = JSONObject().put("app", app).put("session", take)
        .put("variant", if (light) LIGHT else "full").put("encrypted", "non").put("algorithm", ALGORITHM)
        .put("segments", entries).apply {
            if (!light) put("tracks", JSONArray(if (announced) listOf(LIGHT) else emptyList<String>()))
            if (interrupted && !open) put("interrupted", true)
            if (finishedAt > 0 && !open) put("finishedAtMs", finishedAt)
        }.toString().toByteArray()

    /** Liste d'une prise finie dont il ne reste que la vidéo entière : l'ordinateur la prendra telle quelle. */
    @Synchronized
    fun bytesWithWhole(video: File): ByteArray {
        val whole = JSONObject().put("file", video.name).put("bytes", video.length())
            .put("durationMs", (listed.lastOrNull()?.endUs ?: 0) / 1000).put("sha256", sha256(video).hex())
        return JSONObject(bytes().decodeToString()).put("complete", JSONArray().put(whole)).toString().toByteArray()
    }

    /** Écrit à côté, forcé sur le disque, puis renommé : batterie vide à cet instant, l'ancienne reste entière. */
    private fun write(): Boolean {
        val part = File(dir, "$NAME.part")
        writtenAt = now()
        try {
            FileOutputStream(part).use {
                it.write(bytes())
                it.fd.sync()
            }
            if (part.renameTo(file)) return true
            journal.note("liste", "impossible à remplacer")
        } catch (e: IOException) {
            journal.note("liste", "non écrite", e)
        }
        return false
    }

    private fun sync(f: File) = FileInputStream(f).use { it.fd.sync() }

    private fun enter(entry: JSONObject) {
        entries.put(entry)
        val name = entry.getString("file").substringAfterLast('/')
        listed += Listed(name, entry.getLong("startUs"), entry.getLong("durationMs") * 1000)
        chain = entry.getString("chain").unhex()
    }

    /** Reprend ce qui avait été écrit, puis noté dans le carnet. Sa dernière ligne peut être coupée. */
    private fun load() {
        val old = parse(file)
        old?.optString("app")?.takeIf { it.isNotEmpty() }?.let { app = it }
        finishedAt = old?.optLong("finishedAtMs") ?: 0
        interrupted = old?.optBoolean("interrupted") == true
        old?.optJSONArray("segments")?.let { a -> for (i in 0 until a.length()) enter(a.getJSONObject(i)) }
        old?.optJSONArray("tracks")?.let { announced = it.length() > 0 }
        if (finishedAt > 0 || !notebook.exists()) return
        val known = listed.mapTo(HashSet()) { it.name }
        for (line in notebook.readLines()) {
            val entry = try {
                JSONObject(line)
            } catch (e: JSONException) {
                journal.note("liste", "carnet coupé en route (${e.javaClass.simpleName})")
                break
            }
            if (known.add(entry.getString("file").substringAfterLast('/'))) enter(entry)
        }
    }

    private fun parse(f: File): JSONObject? = try {
        if (f.exists()) JSONObject(f.readText()) else null
    } catch (e: JSONException) {
        journal.note("liste", "illisible (${e.javaClass.simpleName})")
        null
    }

    companion object {
        const val NAME = "manifest.json"
        private const val LIGHT = "light"
        private const val NOTEBOOK = ".manifest.json.carnet"
        private const val ALGORITHM =
            "chain_n = SHA-256(chain_{n-1} || SHA-256(segment_n)), chain_0 = 32 octets nuls"

        /** Liste qui commence, dans le dossier de la prise ou de sa copie légère. [app] : nom et version de Témoin. */
        fun begin(dir: File, app: String, journal: Journal, now: () -> Long = System::currentTimeMillis) =
            Manifest(dir, app, journal, now)

        /** Liste finie, ou null si elle ne l'est pas, ou ne se lit pas. */
        fun read(dir: File, journal: Journal): Manifest? = try {
            Manifest(dir, "", journal, System::currentTimeMillis).apply { load() }.takeIf { it.finished }
        } catch (e: JSONException) {
            journal.note("liste", "${dir.name} incomplète (${e.javaClass.simpleName})")
            null
        }

        /**
         * Referme la liste d'une prise coupée net : ce qui était noté, puis les morceaux terminés juste avant.
         * [durationUs] : durée lue dans le fichier, 0 s'il est illisible.
         */
        fun close(
            dir: File, app: String, journal: Journal, now: () -> Long = System::currentTimeMillis,
            durationUs: (File) -> Long,
        ) {
            val m = Manifest(dir, app, journal, now)
            m.load()
            if (m.finished) return
            val known = m.listed.mapTo(HashSet()) { it.name }
            val here = File(dir, m.prefix).listFiles { f -> Names.isPiece(f.name) }.orEmpty()
            for (f in here.sortedBy { it.name }) {
                if (f.name in known) continue
                val length = durationUs(f)
                if (length > 0) m.add(f, m.listed.lastOrNull()?.endUs ?: 0, length)
                else journal.note("liste", "${f.name} illisible, laissé de côté")
            }
            m.finish(cut = true)
        }

        private fun sha256(f: File): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s ->
                val b = ByteArray(1 shl 16)
                while (true) {
                    val n = s.read(b)
                    if (n < 0) break
                    md.update(b, 0, n)
                }
            }
            return md.digest()
        }

        private fun ByteArray.hex() = joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
        private fun String.unhex() = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
