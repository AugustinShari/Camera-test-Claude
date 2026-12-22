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
 *  - les morceaux d'origine et leurs preuves restent intacts dans le dossier de réception : la vidéo assemblée est une copie pratique ;
 *  - une vidéo réussie n'est jamais remplacée par une moins bonne, même si les morceaux d'origine sont effacés ou abîmés ensuite.
 *
 * Face à un téléphone saisi, qui connaît le mot de passe de réception, ce qui est arrivé en premier fait foi (voir [Journal]) :
 * un faux manifeste envoyé après coup n'enlève rien à la vidéo, et de faux morceaux finissent à part, dans une vidéo « suite non verifiee ».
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

    /** Un morceau reçu ; position et durée en microsecondes. [files] : l'original, puis les autres contenus reçus ensuite sous le même nom. */
    private class Piece(val index: Int, val files: List<File>, val sha: String?, val startUs: Long?, var durationUs: Long,
                        /** Empreinte notée à l'arrivée, si le morceau est arrivé AVANT que le manifeste ne l'annonce : il fait alors foi. */
                        val trusted: String?) {
        val file get() = files[0]
        val locked = file.name.endsWith(".age")
        /** Position dans la prise, estimée si le manifeste ne la donne pas. */
        var at = 0L
        val end get() = at + durationUs
        var plain: File? = null
        var verified = false
    }
    private class Whole(val file: File, val sha: String)
    /** Une suite de morceaux (HD ou légère) et ce que son manifeste en dit. [late] : morceaux inconnus, arrivés après la fin annoncée. */
    private class Track(val pieces: List<Piece>, val late: List<Piece>, val expected: Int, val finished: Boolean, val whole: List<Whole>?) {
        /** Tout est arrivé et le téléphone a annoncé la fin. */
        val complete get() = finished && expected > 0 && pieces.count { it.sha != null } == expected
        val missing get() = expected - pieces.count { it.sha != null }
    }

    /**
     * Ce que le récepteur a noté à l'arrivée de chaque fichier. Il départage un morceau et un manifeste qui se contredisent :
     * un téléphone saisi ne peut mentir qu'après coup, donc le premier arrivé fait foi.
     */
    private class Journal(dir: File) {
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
        /** Empreinte à l'arrivée du morceau [path], s'il est arrivé avant le premier manifeste qui l'annonce ([i]e de la liste). */
        fun arrivedBeforeAnnounced(path: String, manifest: String, i: Int): String? {
            val (at, sha) = arrived[path] ?: return null
            val announced = listed[manifest]?.firstOrNull { it.second > i }?.first ?: return null
            return sha.takeIf { at < announced }
        }
        fun arrivedBeforeEnd(path: String, manifest: String): Boolean { val at = arrived[path]?.first ?: return false; return at < (ends[manifest] ?: return false) }
    }

    /** Inventaire du dossier [sub] de la prise, d'après le manifeste [manifest] (chemins relatifs à la prise). */
    private fun track(dir: File, manifest: String, sub: String, journal: Journal, wholes: Boolean): Track {
        val j = runCatching { File(dir, manifest).takeIf { it.length() < 100_000_000 }?.let { JSONObject(it.readText()) } }.getOrNull()
        val segs = j?.optJSONArray("segments"); val whole = j?.optJSONArray("complete")
        val listed = HashMap<String, Pair<Int, JSONObject>>()
        for (i in 0 until (segs?.length() ?: 0)) segs!!.optJSONObject(i)?.let { listed.putIfAbsent(it.optString("file").substringAfterLast('/'), i to it) }
        val closed = j?.has("finishedAtMs") == true
        val late = ArrayList<Piece>(); val pieces = ArrayList<Piece>()
        File(dir, sub).listFiles().orEmpty().mapNotNull { f -> PIECE.matchEntire(f.name)?.let { m -> m.groupValues[1].toInt() to f } }
            .groupBy({ it.first }, { it.second }).toSortedMap().forEach { (n, l) ->
                val files = l.sortedWith(compareBy({ Receiver.OTHER in it.name }, { it.name.length }, { it.name })).take(20) // l'original d'abord, en clair de préférence
                val path = "$sub/${files[0].name}"
                val (i, e) = listed["seg_" + files[0].name.substringAfter("seg_").substringBefore('.') + ".mp4"] ?: (-1 to null)
                val p = Piece(n, files, e?.optString("sha256")?.takeIf { it.length == 64 }, if (e?.has("startUs") == true) e.optLong("startUs") else null,
                    (e?.optLong("durationMs") ?: 0) * 1000 + if (e != null) FRAME_US else 0, if (e == null) null else journal.arrivedBeforeAnnounced(path, manifest, i))
                if (closed && e == null && !journal.arrivedBeforeEnd(path, manifest)) late += p else pieces += p
            }
        for (list in listOf(pieces, late)) {
            // Position des morceaux sans repère (manifeste pas encore arrivé, ancienne version de l'app) : à la suite, trous compris.
            val typical = (list.ifEmpty { pieces }).map { it.durationUs }.filter { it > 0 }.sorted().let { if (it.isEmpty()) 0L else it[it.size / 2] }
            list.forEachIndexed { i, p ->
                if (p.durationUs <= 0) p.durationUs = runCatching { if (p.locked) typical else Mp4Join.probe(p.file).durationMs * 1000 }.getOrDefault(typical)
                val prev = list.getOrNull(i - 1)
                p.at = p.startUs ?: if (prev == null) (p.index - 1) * typical else prev.end + (p.index - prev.index - 1) * typical
            }
        }
        // Fichier complet déjà recollé par le téléphone (dossier copié d'un NAS).
        val w = if (!wholes || whole == null || whole.length() == 0) null else (0 until whole.length()).map { whole.getJSONObject(it) }.map { c ->
            val n = c.getString("file").substringAfterLast('/')
            listOf(File(dir, n), File(dir, "$n.age")).firstOrNull { it.isFile }?.let { Whole(it, c.optString("sha256")) }
        }.let { l -> if (l.any { it == null }) null else l.filterNotNull() }
        return Track(pieces, late, listed.size, closed || (whole?.length() ?: 0) > 0, w)
    }

    // ------------------------------------------------------------------ décision et assemblage

    /** Examine une prise et l'assemble si c'est le moment. Renvoie son état. */
    fun process(name: String, force: Boolean = false): Recording? {
        val dir = File(root, name)
        if (!dir.isDirectory || name.startsWith(".")) { known.remove(name); return null }
        val journal = Journal(dir)
        val lightDir = if (File(dir, "version-legere").isDirectory || !File(dir, "light").isDirectory) "version-legere" else "light"
        val hd = track(dir, "manifest.json", "morceaux", journal, wholes = true)
        val light = track(dir, "$lightDir/manifest.json", lightDir, journal, wholes = false)
        val front = track(dir, "manifest-avant.json", "morceaux-avant", journal, wholes = true)
        val tracks = listOf(hd, light, front)
        val files = tracks.flatMap { t -> (t.pieces + t.late).flatMap { it.files } + t.whole.orEmpty().map { it.file } }
        if (files.isEmpty()) { known.remove(name); return null }
        val last = files.maxOf { it.lastModified() }
        val received = maxOf(hd.pieces.lastOrNull()?.end ?: 0, light.pieces.lastOrNull()?.end ?: 0) / 1000
        fun rec(state: State, detail: String, videos: List<File> = emptyList(), durationMs: Long = received) =
            Recording(name, dir, state, videos, detail, durationMs, hd.pieces.size, last).also { known[name] = it }

        // Le fichier complet du téléphone ne sert que si aucun morceau n'est là : sinon un faux pourrait remplacer ce qui est déjà arrivé.
        val onlyWhole = hd.whole != null && tracks.all { it.pieces.isEmpty() }
        val hdReady = onlyWhole || hd.complete && (front.expected == 0 && front.pieces.isEmpty() || front.complete)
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
        val counts = tracks.map { it.pieces.size }; val late = tracks.sumOf { it.late.size }
        /** Vidéo déjà prête et toujours en place ? */
        val ready = saved?.takeIf { it.outputs.isNotEmpty() && previous.size == it.outputs.size }
        fun keep(s: Saved, detail: String = s.detail) = rec(s.state, detail, previous, s.durationMs)
        val mode = when {
            hdReady -> Mode.HD
            force -> Mode.REST // demande de l'utilisateur : le meilleur de ce qui est arrivé, tout de suite
            // « Utiliser la HD déjà arrivée » : ne pas revenir à la version légère au morceau suivant.
            lightReady && ready?.state == State.PARTIAL && ready.durationMs >= received - 1000 -> if (idle) Mode.REST else return keep(ready)
            lightReady -> Mode.LIGHT
            idle -> Mode.REST
            else -> return rec(State.RECEIVING, if (hd.finished) "Fin de l'envoi : ${hd.expected - hd.missing} morceaux sur ${hd.expected}." else "Enregistrement en cours : ${span(received)} déjà en sécurité ici.", previous)
        }
        if (ready != null) {
            // Morceaux d'origine effacés pour faire de la place : la bonne vidéo reste, elle ne peut plus être refaite.
            if (mode != Mode.HD && (ready.state == State.COMPLETE || ready.counts.size == 3 && counts.indices.any { counts[it] < ready.counts[it] })) return keep(ready)
            // Morceaux inconnus arrivés après la fin : ils seront mis à part une fois les envois calmés, sans toucher à la vidéo.
            if (late != ready.late && !idle && !force && (ready.state == State.COMPLETE || ready.state == State.LIGHT && mode == Mode.LIGHT)) return keep(ready)
            // Vidéo légère complète : ne pas la refaire à chaque morceau HD qui arrive.
            if (mode == Mode.LIGHT && ready.state == State.LIGHT && late == ready.late) return keep(ready, lightText(hd))
        }
        if (files.any { ".mp4.age" in it.name } && identities.isEmpty())
            return rec(State.LOCKED, "Vidéo chiffrée : entrez votre clé de secours pour l'assembler.", previous)
        return assemble(name, dir, mode, hd, light, front, saved, ready, signature, ::rec)
    }

    private fun lightText(hd: Track) = "Vidéo complète en version légère" +
        if (hd.expected > 0) " ; la haute qualité la remplacera dès qu'elle sera arrivée en entier (${hd.expected - hd.missing} morceaux sur ${hd.expected})." else "."

    private enum class Mode { HD, LIGHT, REST }

    private class Notes { var bad = 0; var unsigned = 0; var disputed = 0; var checked = 0; var fromLight = 0; var gaps = 0; val late = ArrayList<String>() }

    private fun assemble(name: String, dir: File, mode: Mode, hd: Track, light: Track, front: Track, saved: Saved?, ready: Saved?, signature: String,
                         rec: (State, String, List<File>, Long) -> Recording): Recording {
        val t0 = System.nanoTime()
        val out = videosDir.apply { mkdirs() }
        val work = File(out, WORK + name).apply { deleteRecursively(); mkdirs() }
        try {
            val previous = saved?.outputs.orEmpty().map { File(out, it.name) }.filter { it.isFile }
            // Vidéo ouverte dans un lecteur (Windows interdit alors de la remplacer) : le savoir avant de travailler pour rien.
            previous.firstOrNull { f -> runCatching { java.io.RandomAccessFile(f, "rw").close() }.isFailure }?.let { throw busy(it) }
            val used = listOf(hd, light, front).flatMap { t -> (t.pieces + t.late).map { it.file } + t.whole.orEmpty().map { it.file } }
            val need = used.sumOf { it.length() * if (it.name.endsWith(".age")) 2 else 1 } + 300L * 1024 * 1024
            if (out.usableSpace < need) throw IOException("espace disque insuffisant, il faut environ ${need / 1_000_000_000 + 1} Go libres")
            rec(State.WORKING, "Assemblage en cours…", previous, saved?.durationMs ?: 0)
            val notes = Notes(); var step = 0; val steps = hd.pieces.size + front.pieces.size + 1
            fun tick() { step++; if (step % 10 == 0) known.computeIfPresent(name) { _, r -> r.copy(progress = (step.toFloat() / steps).coerceAtMost(1f) * 0.6f) } }
            val results = ArrayList<Mp4Join.Output>()

            /** Morceau prêt à être recollé : empreinte contrôlée, déchiffré si besoin, lisible. Sinon faux, et compté. */
            fun usable(p: Piece, tag: String): Boolean {
                tick()
                for ((i, f) in p.files.withIndex()) {
                    val (plain, sha) = open(f, File(work, "$tag-${p.index}-$i.mp4")) ?: continue
                    val match = p.sha == null || p.sha == sha
                    // Contredit par un manifeste arrivé après lui : c'est le manifeste qui est suspect, si le morceau n'a pas changé depuis son arrivée.
                    val kept = !match && i == 0 && p.trusted != null && p.trusted == (if (p.locked) sha256(f) else sha)
                    if (!match && !kept || runCatching { Mp4Join.probe(plain) }.isFailure) continue
                    if (kept) notes.disputed++ else if (p.sha == null) notes.unsigned++ else { notes.checked++; p.verified = true }
                    p.plain = plain; return true
                }
                notes.bad++; return false
            }
            fun join(pieces: List<Mp4Join.Piece>, file: String) {
                val base = known[name]?.progress ?: 0.6f
                results += Mp4Join.join(pieces, File(work, file)) { i, n -> known.computeIfPresent(name) { _, r -> r.copy(progress = base + (1 - base) * i / n) } }
            }
            /** Morceaux HD, et la version légère pour les passages qui manquent. */
            fun mix(hd: List<Piece>, light: List<Piece>): List<Piece> = hd + light.filter { l ->
                val covered = hd.sumOf { (minOf(it.end, l.end) - maxOf(it.at, l.at)).coerceAtLeast(0) }
                l.durationUs - covered > 300_000
            }.also { notes.fromLight += it.size }
            /** Recolle une caméra ; renvoie la qualité obtenue, ou null si rien n'est utilisable. */
            fun camera(t: Track, fallback: Track?, file: String, mode: Mode): State? {
                if (t.pieces.isEmpty() && fallback?.pieces.isNullOrEmpty()) t.whole?.let { w ->
                    val whole = w.mapIndexed { i, x -> open(x.file, File(work, "entier-$i.mp4"))?.takeIf { x.sha.isEmpty() || it.second == x.sha }?.first }
                    if (whole.isNotEmpty() && whole.all { it != null && runCatching { Mp4Join.probe(it) }.isSuccess }) {
                        notes.checked += whole.size; join(whole.map { Mp4Join.Piece(it!!) }, file); return State.COMPLETE
                    }
                }
                val lights by lazy { fallback?.pieces.orEmpty().filter { usable(it, "leger") } }
                if (mode == Mode.LIGHT && lights.isNotEmpty()) { join(lights.map { Mp4Join.Piece(it.plain!!, it.startUs) }, file); return State.LIGHT }
                val good = t.pieces.filter { usable(it, "hd") }
                val full = t.complete && good.size == t.pieces.size && good.all { it.verified }
                val chosen = if (full) good else mix(good, lights)
                if (chosen.isEmpty()) return null
                join(chosen.sortedBy { it.at }.map { Mp4Join.Piece(it.plain!!, it.startUs) }, file)
                return if (full) State.COMPLETE else State.PARTIAL
            }
            /** Morceaux inconnus arrivés après la fin annoncée : à part, pour ne rien perdre et ne rien mélanger. */
            fun leftovers(t: Track, fallback: Track?, file: String) {
                val chosen = mix(t.late.filter { usable(it, "suite") }, fallback?.late.orEmpty().filter { usable(it, "suite-legere") }).sortedBy { it.at }
                if (chosen.isNotEmpty()) { join(chosen.map { Mp4Join.Piece(it.plain!!) }, file); notes.late += file }
            }

            val q = camera(hd, light, "$name.mp4", mode) ?: if (front.pieces.isEmpty() && listOf(hd, light, front).all { it.late.isEmpty() }) throw IOException("aucun morceau utilisable") else State.PARTIAL
            val main = results.sumOf { it.durationMs }
            val qf = if (front.pieces.isNotEmpty() || front.whole != null) camera(front, null, "$name - camera avant.mp4", Mode.REST) else null
            val before = Notes().also { it.bad = notes.bad; it.unsigned = notes.unsigned; it.disputed = notes.disputed; it.checked = notes.checked; it.fromLight = notes.fromLight }
            leftovers(hd, light, "$name - suite non verifiee.mp4"); leftovers(front, null, "$name - camera avant, suite non verifiee.mp4")
            notes.bad = before.bad; notes.unsigned = before.unsigned; notes.disputed = before.disputed; notes.checked = before.checked; notes.fromLight = before.fromLight
            notes.gaps = results.sumOf { it.gaps }
            val state = if (q == State.COMPLETE && qf != null && qf != State.COMPLETE) State.PARTIAL else q
            // Des morceaux ont été abîmés depuis le dernier assemblage : la vidéo déjà faite reste la meilleure.
            if (ready != null && (ready.state == State.COMPLETE && state != State.COMPLETE || main < ready.durationMs - 1000))
                return rec(ready.state, ready.detail, previous, ready.durationMs)
            val detail = describe(state, notes, hd, light, results)
            val published = publish(name, results.map { it.file }, saved)
            Saved(signature, state, detail, main, published.map { Saved.Out(it.name, it.length()) }, listOf(hd, light, front).map { it.pieces.size }, listOf(hd, light, front).sumOf { it.late.size }).write(File(stateDir.apply { mkdirs() }, "$name.json"), notes)
            slowdown[name] = (System.nanoTime() - t0) / 1_000_000
            log("$name : ${published.size.let { if (it == 1) "vidéo assemblée" else "$it vidéos assemblées" }} (${span(main)}). $detail")
            return rec(state, detail, published, main)
        } catch (e: Age.WrongKeyException) {
            return rec(State.LOCKED, "Cette vidéo est chiffrée avec une autre clé de secours.", saved?.outputs?.map { File(out, it.name) }?.filter { it.isFile }.orEmpty(), saved?.durationMs ?: 0)
        } finally { work.deleteRecursively() }
    }

    /** Vidéo en clair (déchiffrée au besoin vers [tmp]) et son empreinte. Null si le contenu chiffré a été altéré. */
    private fun open(f: File, tmp: File): Pair<File, String>? {
        if (".mp4.age" !in f.name) return f to sha256(f)
        val md = MessageDigest.getInstance("SHA-256")
        var wrong = 0
        for (id in identities) {
            md.reset()
            try { tmp.outputStream().buffered().use { o -> DigestOutputStream(o, md).use { d -> f.inputStream().buffered().use { Age.decrypt(it, d, id) } } }; return tmp to hex(md) }
            catch (e: Age.WrongKeyException) { wrong++ }
            catch (e: IOException) { throw e } // disque : à signaler, pas à confondre avec un morceau abîmé
            catch (e: Exception) { break }     // contenu altéré : le chiffrement le détecte
        }
        tmp.delete(); if (wrong == identities.size) throw Age.WrongKeyException()
        return null
    }

    private fun hex(md: MessageDigest) = md.digest().joinToString("") { "%02x".format(it) }
    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return hex(md)
    }

    private fun describe(state: State, n: Notes, hd: Track, light: Track, outs: List<Mp4Join.Output>): String = buildString {
        append(when (state) {
            State.COMPLETE -> "Vidéo complète, empreintes vérifiées."
            State.LIGHT -> lightText(hd)
            else -> if (hd.finished) "Vidéo incomplète" + (if (hd.missing > 0) " : ${hd.missing} morceau(x) sur ${hd.expected} pas encore arrivé(s)." else ".")
                else "Enregistrement interrompu ou téléphone hors réseau : tout ce qui est arrivé est assemblé, la suite sera ajoutée si elle arrive."
        })
        if (state != State.LIGHT && n.fromLight > 0) append(" ${n.fromLight} passage(s) en version légère, faute de haute qualité.")
        if (n.bad > 0) append(" Attention : ${n.bad} morceau(x) abîmé(s) ou modifié(s), écarté(s).")
        if (n.disputed > 0) append(" Attention : ${n.disputed} morceau(x) contredit(s) par un manifeste arrivé après eux ; gardé(s), car inchangé(s) depuis leur arrivée ici.")
        if (n.unsigned > 0) append(" ${n.unsigned} morceau(x) sans empreinte de contrôle (" + (if (hd.finished) "absent(s) du manifeste final)." else "manifeste pas encore arrivé)."))
        if (n.late.isNotEmpty()) append(" Attention : des morceaux inconnus sont arrivés après la fin de la prise ; ils sont à part, dans « ${n.late.joinToString(" » et « ")} ».")
        if (outs.size > 1 && state == State.COMPLETE && outs.none { it.file.name.contains("camera avant") || it.file.name.contains("suite non") }) append(" En ${outs.size} parties : la caméra a été changée pendant la prise.")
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
    private class Saved(val signature: String, val state: State, val detail: String, val durationMs: Long, val outputs: List<Out>, /** Morceaux présents alors : HD, légers, caméra avant. */ val counts: List<Int>, val late: Int) {
        class Out(val name: String, val size: Long)
        fun write(f: File, n: Notes) {
            val j = JSONObject().put("signature", signature).put("etat", state.name).put("detail", detail).put("dureeMs", durationMs)
                .put("videos", JSONArray(outputs.map { JSONObject().put("fichier", it.name).put("octets", it.size) }))
                .put("morceaux", JSONArray(counts)).put("suite", late).put("morceauxContredits", n.disputed)
                .put("morceauxVerifies", n.checked).put("morceauxEcartes", n.bad).put("morceauxSansEmpreinte", n.unsigned).put("passagesLegers", n.fromLight).put("trous", n.gaps)
                .put("assembleLe", java.time.OffsetDateTime.now().toString())
            val tmp = File(f.path + ".tmp"); tmp.writeText(j.toString(2)); Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        companion object {
            fun read(f: File): Saved? = runCatching {
                val j = JSONObject(f.readText()); val v = j.getJSONArray("videos")
                Saved(j.getString("signature"), State.valueOf(j.getString("etat")), j.getString("detail"), j.getLong("dureeMs"),
                    (0 until v.length()).map { v.getJSONObject(it) }.map { Out(it.getString("fichier"), it.getLong("octets")) },
                    j.optJSONArray("morceaux")?.let { c -> (0 until c.length()).map { c.getInt(it) } }.orEmpty(), j.optInt("suite"))
            }.getOrNull()
        }
    }

    companion object {
        /** Sans accent : certains systèmes sans réglage de langue (petits serveurs) refusent les noms accentués. */
        const val VIDEOS = "Videos"
        private const val STATE = ".temoin"
        private const val WORK = ".en-cours-"
        private const val FRAME_US = 33_333L
        private val PIECE = Regex("seg_(\\d{1,9})\\.mp4(\\.age)?(${Regex.escape(Receiver.OTHER)}.*)?")
        private val COUNT = Regex("\\((\\d+) morceaux inscrits")

        fun span(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d h %02d min".format(s / 3600, s / 60 % 60) else if (s >= 60) "%d min %02d s".format(s / 60, s % 60) else "$s s" }
    }
}
