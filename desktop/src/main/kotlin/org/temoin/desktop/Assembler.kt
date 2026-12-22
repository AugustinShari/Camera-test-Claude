package org.temoin.desktop

import org.json.JSONArray
import org.json.JSONObject
import org.temoin.Age
import org.temoin.Mp4Join
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Une seule vidéo par enregistrement : dès que les morceaux d'une prise sont arrivés, ils sont contrôlés un par un
 * (empreinte SHA-256 du manifeste, déchiffrement si nécessaire) puis recollés sans perte dans le dossier « Videos ».
 *
 * Rien n'est jamais perdu :
 *  - téléphone détruit en pleine prise : ce qui est arrivé est assemblé après deux minutes de silence, la version légère
 *    prenant le relais des morceaux HD qui manquent ; si la suite arrive plus tard, la vidéo est refaite toute seule ;
 *  - un morceau abîmé ou modifié est écarté et signalé, jamais mélangé en silence ;
 *  - les morceaux d'origine et leurs preuves restent intacts dans le dossier de réception : la vidéo assemblée est une copie pratique.
 *
 * Le dossier « Videos » est hors de portée du téléphone (le récepteur n'écrit que dans « Temoin »).
 */
class Assembler(
    private val reception: () -> File,
    private val log: (String) -> Unit = {},
    private val idleMs: Long = 120_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class State {
        /** Morceaux en cours d'arrivée. */ RECEIVING,
        /** Assemblage en cours. */ WORKING,
        /** Vidéo complète en haute qualité. */ COMPLETE,
        /** Vidéo complète en version légère, la haute qualité doit encore arriver. */ LIGHT,
        /** Enregistrement interrompu ou incomplet : tout ce qui est arrivé est assemblé. */ PARTIAL,
        /** Chiffré : clé de secours nécessaire. */ LOCKED,
        /** La vidéo a été déplacée ou supprimée du dossier Videos par l'utilisateur. */ REMOVED,
        ERROR,
    }

    data class Recording(
        val name: String, val dir: File, val state: State, val videos: List<File> = emptyList(), val detail: String = "",
        val durationMs: Long = 0, val pieces: Int = 0, val lastMs: Long = 0, val progress: Float? = null,
    )

    val videosDir: File get() = File(reception(), VIDEOS)
    private val root: File get() = File(reception(), Receiver.ROOT)
    private val stateDir: File get() = File(videosDir, STATE)

    /** Clés de secours saisies par l'utilisateur : gardées en mémoire seulement, oubliées à la fermeture. */
    @Volatile var identities: List<Age.Identity> = emptyList()
        set(v) { field = v; known.keys.forEach { touch(it) } }

    private val known = ConcurrentHashMap<String, Recording>()
    val recordings: List<Recording> get() = known.values.sortedByDescending { it.name }

    // ------------------------------------------------------------------ travail de fond

    private val wake = LinkedBlockingQueue<Unit>(1)
    private val dirty = ConcurrentHashMap.newKeySet<String>()
    private val forced = ConcurrentHashMap.newKeySet<String>()
    private val slowdown = ConcurrentHashMap<String, Long>() // durée du dernier assemblage : pas de reprise incessante d'une très longue prise
    @Volatile private var worker: Thread? = null

    /** Un fichier vient d'arriver. */
    fun onReceived(f: File) { sessionOf(f)?.let { touch(it.name) } }
    /** Assembler tout de suite ce qui est arrivé, sans attendre la fin. */
    fun now(name: String) { forced += name; touch(name) }
    private fun touch(name: String) { dirty += name; wake.offer(Unit) }
    private fun sessionOf(f: File): File? { val r = root.canonicalFile; return generateSequence(f.canonicalFile) { it.parentFile }.firstOrNull { it.parentFile == r } }

    @Synchronized
    fun start() {
        if (worker != null) return
        worker = Thread({ loop() }, "assemblage").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }
    @Synchronized fun stop() { worker?.interrupt(); worker = null }

    private fun loop() {
        videosDir.listFiles { f -> f.isDirectory && f.name.startsWith(WORK) }.orEmpty().forEach { it.deleteRecursively() } // assemblage interrompu par une fermeture
        var full = 0L
        while (!Thread.currentThread().isInterrupted) {
            try {
                if (System.nanoTime() - full > 300_000_000_000L || full == 0L) { full = System.nanoTime(); scan().forEach { dirty += it } } // dossiers copiés à la main
                // Les prises à surveiller (en cours, incomplètes) sont relues régulièrement ; les autres seulement si un fichier arrive.
                known.values.filter { it.state == State.RECEIVING }.forEach { dirty += it.name }
                for (n in dirty.toList().sortedDescending()) { dirty -= n; step(n) }
                wake.poll(3, TimeUnit.SECONDS); Thread.sleep(300) // laisse arriver les fichiers d'une même rafale
            } catch (e: InterruptedException) { return }
        }
    }

    private fun scan(): List<String> = root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty().map { it.name }
    private fun step(name: String) {
        try { process(name, forced.remove(name)) } catch (e: InterruptedException) { throw e } catch (e: Throwable) {
            if (known[name]?.detail != (e.message ?: e.javaClass.simpleName)) log("Assemblage de $name impossible : ${e.message ?: e.javaClass.simpleName}")
            known[name] = (known[name] ?: Recording(name, File(root, name), State.ERROR)).copy(state = State.ERROR, detail = e.message ?: e.javaClass.simpleName, progress = null)
        }
    }

    // ------------------------------------------------------------------ inventaire

    /** Un morceau reçu ; position et durée en microsecondes. */
    private class Piece(val index: Int, val file: File, val sha: String?, val startUs: Long?, var durationUs: Long) {
        val locked = file.name.endsWith(".age")
        /** Position dans la prise, estimée si le manifeste ne la donne pas. */
        var at = 0L
        val end get() = at + durationUs
        var plain: File? = null
    }
    private class Whole(val file: File, val sha: String)
    /** Une suite de morceaux (HD ou légère) et ce que son manifeste en dit. */
    private class Track(val pieces: List<Piece>, val expected: Int, val finished: Boolean, val whole: List<Whole>?) {
        /** Tout est arrivé et le téléphone a annoncé la fin. */
        val complete get() = finished && expected > 0 && pieces.count { it.sha != null } == expected
        val missing get() = expected - pieces.count { it.sha != null }
    }

    private fun track(manifest: File, dir: File, wholeDir: File?): Track {
        val j = runCatching { JSONObject(manifest.readText()) }.getOrNull()
        val segs = j?.optJSONArray("segments"); val whole = j?.optJSONArray("complete")
        val listed = HashMap<String, JSONObject>()
        for (i in 0 until (segs?.length() ?: 0)) segs!!.optJSONObject(i)?.let { listed[it.optString("file").substringAfterLast('/')] = it }
        val files = dir.listFiles().orEmpty().mapNotNull { f -> PIECE.matchEntire(f.name)?.let { m -> Triple(m.groupValues[1].toInt(), f, f.name.removeSuffix(".age")) } }
            .groupBy { it.first }.map { (_, l) -> l.minBy { it.second.name.length } } // en clair de préférence
            .sortedBy { it.first }
        val pieces = files.map { (n, f, key) -> val e = listed[key]
            Piece(n, f, e?.optString("sha256")?.takeIf { it.length == 64 }, if (e?.has("startUs") == true) e.optLong("startUs") else null, (e?.optLong("durationMs") ?: 0) * 1000 + if (e != null) FRAME_US else 0) }
        // Position des morceaux sans repère (manifeste pas encore arrivé, ancienne version de l'app) : à la suite, trous compris.
        val typical = pieces.map { it.durationUs }.filter { it > 0 }.sorted().let { if (it.isEmpty()) 0L else it[it.size / 2] }
        pieces.forEachIndexed { i, p ->
            if (p.durationUs <= 0) p.durationUs = runCatching { if (p.locked) typical else Mp4Join.probe(p.file).durationMs * 1000 }.getOrDefault(typical)
            val prev = pieces.getOrNull(i - 1)
            p.at = p.startUs ?: if (prev == null) (p.index - 1) * typical else prev.end + (p.index - prev.index - 1) * typical
        }
        val done = j != null && (j.has("finishedAtMs") || (whole?.length() ?: 0) > 0)
        // Fichier complet déjà recollé par le téléphone (anciennes versions, dossier copié d'un NAS).
        val w = if (wholeDir == null || whole == null || whole.length() == 0) null else (0 until whole.length()).map { whole.getJSONObject(it) }.map { c ->
            val n = c.getString("file").substringAfterLast('/')
            listOf(File(wholeDir, n), File(wholeDir, "$n.age")).firstOrNull { it.isFile }?.let { Whole(it, c.optString("sha256")) }
        }.let { l -> if (l.any { it == null }) null else l.filterNotNull() }
        return Track(pieces, listed.size, done, w)
    }

    /** Caméra d'une prise : principale, ou avant (double caméra). */
    private class Camera(val suffix: String, val label: String)

    // ------------------------------------------------------------------ décision et assemblage

    /** Examine une prise et l'assemble si c'est le moment. Renvoie son état. */
    fun process(name: String, force: Boolean = false): Recording? {
        val dir = File(root, name)
        if (!dir.isDirectory || name.startsWith(".")) { known.remove(name); return null }
        val hd = track(File(dir, "manifest.json"), File(dir, "morceaux"), dir)
        val lightDir = listOf(File(dir, "version-legere"), File(dir, "light")).firstOrNull { it.isDirectory } ?: File(dir, "version-legere")
        val light = track(File(lightDir, "manifest.json"), lightDir, null)
        val front = track(File(dir, "manifest-avant.json"), File(dir, "morceaux-avant"), dir)
        val all = hd.pieces + light.pieces + front.pieces
        val files = all.map { it.file } + (hd.whole.orEmpty() + front.whole.orEmpty()).map { it.file }
        if (files.isEmpty()) { known.remove(name); return null }
        val last = files.maxOf { it.lastModified() }
        val received = maxOf(hd.pieces.lastOrNull()?.end ?: 0, light.pieces.lastOrNull()?.end ?: 0) / 1000
        fun rec(state: State, detail: String, videos: List<File> = emptyList(), durationMs: Long = received) =
            Recording(name, dir, state, videos, detail, durationMs, hd.pieces.size, last).also { known[name] = it }

        val hdReady = (hd.complete || hd.whole != null) && (front.expected == 0 && front.pieces.isEmpty() || front.complete || front.whole != null)
        val lightReady = light.complete && (hd.finished || hd.expected == 0)
        val wait = maxOf(idleMs, (slowdown[name] ?: 0) * 10)
        val idle = (clock() - last).let { it >= wait || it < -60_000 } // heure du téléphone ou du PC déréglée : ne pas attendre pour toujours

        val saved = Saved.read(File(stateDir, "$name.json"))
        val signature = signature(files, hd, light, front)
        if (saved != null && saved.signature == signature && !force) {
            val outs = saved.outputs.map { File(videosDir, it.name) }
            if (outs.all { it.isFile }) return rec(saved.state, saved.detail, outs, saved.durationMs)
            return rec(State.REMOVED, "Vidéo déplacée ou supprimée du dossier Videos (les morceaux d'origine sont toujours là).", outs.filter { it.isFile }, saved.durationMs)
        }
        // Rien de neuf à montrer : garder la vidéo déjà prête pendant que la suite arrive.
        val previous = saved?.outputs?.map { File(videosDir, it.name) }?.filter { it.isFile }.orEmpty()
        val mode = when {
            hdReady -> Mode.HD
            force -> Mode.REST // demande de l'utilisateur : le meilleur de ce qui est arrivé, tout de suite
            // Vidéo légère complète : la montrer sans attendre la HD, et ne pas la refaire à chaque morceau HD qui arrive.
            lightReady -> if (saved?.state == State.LIGHT && previous.isNotEmpty())
                return rec(State.LIGHT, "Vidéo complète en version légère ; la haute qualité la remplacera dès qu'elle sera arrivée en entier (${hd.expected - hd.missing} morceaux sur ${hd.expected}).", previous, saved.durationMs)
                else Mode.LIGHT
            idle -> Mode.REST
            else -> return rec(State.RECEIVING, if (hd.finished) "Fin de l'envoi : ${hd.expected - hd.missing} morceaux sur ${hd.expected}." else "Enregistrement en cours : ${span(received)} déjà en sécurité ici.", previous)
        }
        if (files.any { it.name.endsWith(".age") } && identities.isEmpty())
            return rec(State.LOCKED, "Vidéo chiffrée : entrez votre clé de secours pour l'assembler.", previous)
        return assemble(name, dir, mode, hd, light, front, saved, signature, ::rec)
    }

    private enum class Mode { HD, LIGHT, REST }

    private class Notes { var bad = 0; var unsigned = 0; var checked = 0; var fromLight = 0; var gaps = 0 }

    private fun assemble(name: String, dir: File, mode: Mode, hd: Track, light: Track, front: Track, saved: Saved?, signature: String,
                         rec: (State, String, List<File>, Long) -> Recording): Recording {
        val t0 = System.nanoTime()
        val out = videosDir.apply { mkdirs() }
        val work = File(out, WORK + name).apply { deleteRecursively(); mkdirs() }
        try {
            val previous = saved?.outputs.orEmpty().map { File(out, it.name) }.filter { it.isFile }
            // Vidéo ouverte dans un lecteur (Windows interdit alors de la remplacer) : le savoir avant de travailler pour rien.
            previous.firstOrNull { f -> runCatching { java.io.RandomAccessFile(f, "rw").close() }.isFailure }?.let { throw busy(it) }
            val used = listOf(hd, light, front).flatMap { t -> t.pieces.map { it.file } + t.whole.orEmpty().map { it.file } }
            val need = used.sumOf { it.length() * if (it.name.endsWith(".age")) 2 else 1 } + 300L * 1024 * 1024
            if (out.usableSpace < need) throw IOException("espace disque insuffisant, il faut environ ${need / 1_000_000_000 + 1} Go libres")
            rec(State.WORKING, "Assemblage en cours…", previous, saved?.durationMs ?: 0)
            val notes = Notes(); var step = 0; val steps = hd.pieces.size + front.pieces.size + 1
            fun tick() { step++; if (step % 10 == 0) known.computeIfPresent(name) { _, r -> r.copy(progress = (step.toFloat() / steps).coerceAtMost(1f) * 0.6f) } }
            val results = ArrayList<Mp4Join.Output>()

            /** Morceau prêt à être recollé : empreinte contrôlée, déchiffré si besoin, lisible. Sinon null, et compté. */
            fun ready(p: Piece, tag: String): Boolean {
                tick()
                val plain = open(p.file, p.sha, File(work, "$tag-${p.index}.mp4")) ?: run { notes.bad++; return false }
                if (runCatching { Mp4Join.probe(plain) }.isFailure) { notes.bad++; return false }
                if (p.sha == null) notes.unsigned++ else notes.checked++
                p.plain = plain; return true
            }
            fun join(pieces: List<Mp4Join.Piece>, file: String) {
                val base = known[name]?.progress ?: 0.6f
                results += Mp4Join.join(pieces, File(work, file)) { i, n -> known.computeIfPresent(name) { _, r -> r.copy(progress = base + (1 - base) * i / n) } }
            }
            /** Recolle une caméra ; renvoie la qualité obtenue. */
            fun camera(t: Track, fallback: Track?, file: String, mode: Mode): State? {
                val lights by lazy { fallback?.pieces.orEmpty().filter { ready(it, "leger") } }
                if (mode == Mode.LIGHT && lights.isNotEmpty()) { join(lights.map { Mp4Join.Piece(it.plain!!, it.startUs) }, file); notes.fromLight = lights.size; return State.LIGHT }
                val good = t.pieces.filter { ready(it, "hd") }
                // Fichier complet du téléphone : utilisé seulement s'il manque des morceaux.
                if (!(t.complete && good.size == t.pieces.size)) t.whole?.let { w ->
                    val whole = w.mapIndexed { i, x -> open(x.file, x.sha, File(work, "entier-$i.mp4")) }
                    if (whole.isNotEmpty() && whole.all { it != null && runCatching { Mp4Join.probe(it) }.isSuccess }) {
                        notes.bad = 0; notes.unsigned = 0; notes.checked = whole.size
                        join(whole.map { Mp4Join.Piece(it!!) }, file); return State.COMPLETE
                    }
                }
                // Morceaux HD, et la version légère pour les passages qui manquent.
                val chosen = good.toMutableList()
                if (!(t.complete && good.size == t.pieces.size)) for (l in lights) {
                    val covered = good.sumOf { (minOf(it.end, l.end) - maxOf(it.at, l.at)).coerceAtLeast(0) }
                    if (l.durationUs - covered > 300_000) { chosen += l; notes.fromLight++ }
                }
                if (chosen.isEmpty()) return null
                join(chosen.sortedBy { it.at }.map { Mp4Join.Piece(it.plain!!, it.startUs) }, file)
                return if (t.complete && good.size == t.pieces.size) State.COMPLETE else State.PARTIAL
            }

            val q = camera(hd, light, "$name.mp4", mode) ?: if (front.pieces.isEmpty()) throw IOException("aucun morceau utilisable") else State.PARTIAL
            val main = results.sumOf { it.durationMs }
            val qf = if (front.pieces.isNotEmpty() || front.whole != null) camera(front, null, "$name - camera avant.mp4", Mode.REST) else null
            notes.gaps = results.sumOf { it.gaps }
            val state = if (q == State.COMPLETE && qf != null && qf != State.COMPLETE) State.PARTIAL else q
            val detail = describe(state, notes, hd, light, results)
            val published = publish(name, results.map { it.file }, saved)
            Saved(signature, state, detail, main, published.map { Saved.Out(it.name, it.length()) }).write(File(stateDir.apply { mkdirs() }, "$name.json"), notes)
            slowdown[name] = (System.nanoTime() - t0) / 1_000_000
            log("$name : ${published.size.let { if (it == 1) "vidéo assemblée" else "$it vidéos assemblées" }} (${span(main)}). $detail")
            return rec(state, detail, published, main)
        } catch (e: Age.WrongKeyException) {
            return rec(State.LOCKED, "Cette vidéo est chiffrée avec une autre clé de secours.", saved?.outputs?.map { File(out, it.name) }?.filter { it.isFile }.orEmpty(), saved?.durationMs ?: 0)
        } finally { work.deleteRecursively() }
    }

    /** Contrôle l'empreinte (vidéo en clair) et déchiffre au besoin vers [tmp]. Null si le contenu ne correspond pas. */
    private fun open(f: File, sha: String?, tmp: File): File? {
        val md = MessageDigest.getInstance("SHA-256")
        val plain = if (f.name.endsWith(".age")) {
            var wrong = 0; var done = false
            for (id in identities) {
                md.reset()
                try { tmp.outputStream().buffered().use { o -> DigestOutputStream(o, md).use { d -> f.inputStream().buffered().use { Age.decrypt(it, d, id) } } }; done = true; break }
                catch (e: Age.WrongKeyException) { wrong++ }
                catch (e: IOException) { throw e } // disque : à signaler, pas à confondre avec un morceau abîmé
                catch (e: Exception) { break }     // contenu altéré : le chiffrement le détecte
            }
            if (!done) { tmp.delete(); if (wrong == identities.size) throw Age.WrongKeyException() else return null }
            tmp
        } else { f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }; f }
        val hex = md.digest().joinToString("") { "%02x".format(it) }
        return if (sha == null || sha.isEmpty() || sha == hex) plain else null
    }

    private fun describe(state: State, n: Notes, hd: Track, light: Track, outs: List<Mp4Join.Output>): String = buildString {
        append(when (state) {
            State.COMPLETE -> "Vidéo complète, empreintes vérifiées."
            State.LIGHT -> "Vidéo complète en version légère" + if (hd.expected > 0) " ; la haute qualité la remplacera dès qu'elle sera arrivée en entier (${hd.expected - hd.missing} morceaux sur ${hd.expected})." else "."
            else -> if (hd.finished) "Vidéo incomplète" + (if (hd.missing > 0) " : ${hd.missing} morceau(x) sur ${hd.expected} pas encore arrivé(s)." else ".")
                else "Enregistrement interrompu ou téléphone hors réseau : tout ce qui est arrivé est assemblé, la suite sera ajoutée si elle arrive."
        })
        if (state != State.LIGHT && n.fromLight > 0) append(" ${n.fromLight} passage(s) en version légère, faute de haute qualité.")
        if (n.bad > 0) append(" Attention : ${n.bad} morceau(x) abîmé(s) ou modifié(s), écarté(s).")
        if (n.unsigned > 0) append(" ${n.unsigned} morceau(x) sans empreinte de contrôle (manifeste pas encore arrivé).")
        if (outs.size > 1 && state == State.COMPLETE && outs.none { it.file.name.contains("camera avant") }) append(" En ${outs.size} parties : la caméra a été changée pendant la prise.")
    }

    /** Remplace les anciennes vidéos par les nouvelles, sans jamais toucher à un fichier que l'utilisateur a modifié ou ajouté. */
    private fun publish(name: String, files: List<File>, saved: Saved?): List<File> {
        val out = videosDir
        val ours = saved?.outputs.orEmpty().associateBy { it.name }
        fun isOurs(f: File) = ours[f.name]?.size == f.length()
        val done = ArrayList<File>()
        for (f in files) {
            var dst = File(out, f.name); var i = 2
            while (dst.exists() && !isOurs(dst)) { dst = File(out, f.name.removeSuffix(".mp4") + " ($i).mp4"); i++ }
            try { Files.move(f.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING) } catch (e: IOException) { throw busy(dst) }
            done += dst
        }
        // Parties devenues inutiles (la haute qualité a tout remplacé) : seulement celles que nous avons créées, inchangées.
        ours.keys.map { File(out, it) }.filter { it !in done && it.isFile && isOurs(it) }.forEach { it.delete() }
        return done
    }

    private fun busy(f: File) = IOException("${f.name} est ouverte dans un autre logiciel : fermez-la, elle sera mise à jour toute seule")

    /** Change dès qu'un morceau, une fin de prise ou une clé arrive : c'est ce qui décide de refaire la vidéo. */
    private fun signature(files: List<File>, vararg t: Track): String {
        val md = MessageDigest.getInstance("SHA-256")
        files.sortedBy { it.path }.forEach { md.update("${it.parentFile.name}/${it.name}:${it.length()}:${it.lastModified()}\n".toByteArray()) }
        t.forEach { x -> md.update("${x.finished}:${x.expected}:${x.pieces.count { it.sha != null }}\n".toByteArray()) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Mémoire d'un assemblage : ce qui a été utilisé et produit. */
    private class Saved(val signature: String, val state: State, val detail: String, val durationMs: Long, val outputs: List<Out>) {
        class Out(val name: String, val size: Long)
        fun write(f: File, n: Notes) {
            val j = JSONObject().put("signature", signature).put("etat", state.name).put("detail", detail).put("dureeMs", durationMs)
                .put("videos", JSONArray(outputs.map { JSONObject().put("fichier", it.name).put("octets", it.size) }))
                .put("morceauxVerifies", n.checked).put("morceauxEcartes", n.bad).put("morceauxSansEmpreinte", n.unsigned).put("passagesLegers", n.fromLight).put("trous", n.gaps)
                .put("assembleLe", java.time.OffsetDateTime.now().toString())
            val tmp = File(f.path + ".tmp"); tmp.writeText(j.toString(2)); Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        companion object {
            fun read(f: File): Saved? = runCatching {
                val j = JSONObject(f.readText()); val v = j.getJSONArray("videos")
                Saved(j.getString("signature"), State.valueOf(j.getString("etat")), j.getString("detail"), j.getLong("dureeMs"),
                    (0 until v.length()).map { v.getJSONObject(it) }.map { Out(it.getString("fichier"), it.getLong("octets")) })
            }.getOrNull()
        }
    }

    companion object {
        /** Sans accent : certains systèmes sans réglage de langue (petits serveurs) refusent les noms accentués. */
        const val VIDEOS = "Videos"
        private const val STATE = ".temoin"
        private const val WORK = ".en-cours-"
        private const val FRAME_US = 33_333L
        private val PIECE = Regex("seg_(\\d{1,9})\\.mp4(\\.age)?")

        fun span(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d h %02d min".format(s / 3600, s / 60 % 60) else if (s >= 60) "%d min %02d s".format(s / 60, s % 60) else "$s s" }
    }
}
