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
 *  - téléphone détruit en pleine prise : ce qui est arrivé est assemblé après deux minutes de silence. La vidéo principale est
 *    celle des deux versions (haute qualité ou légère) qui montre le plus de la prise, l'autre est rangée à côté si elle montre
 *    autre chose ; si la suite arrive plus tard, la vidéo est refaite toute seule ;
 *  - un morceau abîmé ou modifié est écarté et signalé, jamais mélangé en silence ;
 *  - les morceaux d'origine et leurs preuves restent intacts dans le dossier de réception : la vidéo assemblée est une copie pratique ;
 *  - une vidéo réussie n'est jamais remplacée par une moins bonne, même si les morceaux d'origine sont effacés ou abîmés ensuite ;
 *  - une vidéo déjà faite ne disparaît jamais du dossier « Videos », et garde son nom, tant que la nouvelle ne contient pas tout ce qu'elle montrait
 *    (voir [publish]) : après une coupure, rien ne dit que la suite vient encore du même téléphone, ni de la même personne.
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
    /** Des enregistrements ne sont plus ici : supprimés par le logiciel, ou à la main. */
    private val onGone: (List<String>) -> Unit = {},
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
        /** Des morceaux chiffrés n'ont pas pu être ouverts : une clé de secours compléterait la vidéo. */
        val needsKey: Boolean = false,
    )

    val videosDir: File get() = File(reception(), VIDEOS)
    private val root: File get() = File(reception(), Receiver.ROOT)
    private val stateDir: File get() = File(videosDir, STATE)

    /** Clés de secours saisies par l'utilisateur : gardées en mémoire seulement, oubliées à la fermeture. */
    @Volatile var identities: List<Age.Identity> = emptyList()
        set(v) { field = v; known.keys.forEach { touch(it) } }

    /** Clés déjà essayées sur une prise dont des morceaux restent fermés : une clé nouvelle la fait refaire. */
    private val tried = ConcurrentHashMap<String, List<Age.Identity>>()
    private val known = ConcurrentHashMap<String, Recording>()
    /** Celles du dossier de réception choisi : la vidéo d'une prise restée dans un ancien dossier n'est pas ici, « Supprimer » la manquerait. */
    val recordings: List<Recording> get() = root.let { here -> known.values.filter { it.dir.parentFile == here } }.sortedByDescending { it.name }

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

    /** Prévenir le téléphone ne fait jamais échouer une suppression. */
    private fun tell(gone: List<String>) { runCatching { onGone(gone) }.onFailure { log("Téléphone non prévenu (${it.javaClass.simpleName}).") } }

    private var watchedRoot: File? = null; private var emptySince: Long? = null
    /**
     * Dossiers supprimés à la main. Autre dossier de réception choisi, ou disque débranché : rien n'est « supprimé », on n'alarme personne. Tout le dossier
     * d'un coup : il est peut-être en train d'être déplacé, et le nouveau n'est pas encore choisi ici. Le téléphone ne revient pas sur une annonce : attendre.
     */
    internal fun vanished() {
        val here = root; val same = here == watchedRoot; watchedRoot = here
        if (!same || !reception().isDirectory) { emptySince = null; return }
        if (here.isDirectory) emptySince = null else { val since = emptySince ?: clock().also { emptySince = it }; if (clock() - since < MOVING_MS) return }
        val gone = known.values.filter { !it.dir.isDirectory && it.dir.parentFile == here }.map { it.name }
        if (gone.isEmpty() || !reception().isDirectory) return // disque débranché pendant ce contrôle
        gone.forEach { known.remove(it) }; tell(gone)
    }

    private fun loop() {
        videosDir.listFiles { f -> f.isDirectory && f.name.startsWith(WORK) }.orEmpty().forEach { it.deleteRecursively() } // assemblage interrompu par une fermeture
        var full = 0L; var looked = 0L
        while (!Thread.currentThread().isInterrupted) {
            try {
                if (System.nanoTime() - full > 300_000_000_000L || full == 0L) { full = System.nanoTime(); scan().forEach { dirty += it } } // dossiers copiés à la main
                if (System.nanoTime() - looked > 20_000_000_000L) { looked = System.nanoTime(); vanished() }
                // Les prises à surveiller (en cours, incomplètes) sont relues régulièrement ; les autres seulement si un fichier arrive.
                known.values.filter { it.state == State.RECEIVING }.forEach { dirty += it.name }
                for (n in dirty.toList().sortedDescending()) { dirty -= n; step(n) }
                wake.poll(3, TimeUnit.SECONDS); Thread.sleep(300) // laisse arriver les fichiers d'une même rafale
            } catch (e: InterruptedException) { return } catch (e: Throwable) { try { Thread.sleep(3_000) } catch (i: InterruptedException) { return } } // mémoire ou disque : on réessaie
        }
    }

    private fun scan(): List<String> = root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty().map { it.name }
    private fun step(name: String) {
        try { synchronized(files) { process(name, forced.remove(name)) } } catch (e: InterruptedException) { throw e } catch (e: Throwable) {
            if (known[name]?.detail != (e.message ?: e.javaClass.simpleName)) log("Assemblage de $name impossible : ${e.message ?: e.javaClass.simpleName}")
            known[name] = (known[name] ?: Recording(name, File(root, name), State.ERROR)).copy(state = State.ERROR, detail = e.message ?: e.javaClass.simpleName, progress = null)
        }
    }

    // ------------------------------------------------------------------ suppression

    /** Peut être supprimée : rien n'est en train d'y arriver ni d'y être assemblé. */
    fun deletable(r: Recording) = r.state != State.RECEIVING && r.state != State.WORKING
    /** Le téléphone a dit ne plus l'avoir. */
    fun lastCopy(r: Recording) = File(r.dir, Receiver.GONE).isFile

    /**
     * Met à la corbeille la vidéo, ses morceaux (sans quoi elle se referait toute seule) et son rapport. Renvoie null, ou la raison d'un refus.
     * La vidéo d'abord : ouverte dans un lecteur, elle bloque, et rien d'autre n'est touché. [trash] : faux si le système a refusé.
     */
    fun delete(name: String, trash: (File) -> Boolean): String? = synchronized(files) {
        val r = known[name]?.takeIf { it.dir.parentFile == root } ?: return "elle n'est plus dans ce dossier de réception"
        if (!deletable(r)) return "elle est encore en train d'arriver"
        val state = File(stateDir, "$name.json")
        val left = Saved.read(state)?.pending.orEmpty().filter { File(videosDir, it.name).length() == it.size }.map { File(videosDir, it.name) }
        val ours = (outputs(videosDir, name).map { it.file } + left).distinct() + File(videosDir, "$name - rapport de preuve.html")
        for (f in ours.filter { it.isFile } + r.dir) if (f.exists() && !(trash(f) && !f.exists())) return "${f.name} est ouverte dans un autre logiciel, ou la corbeille l'a refusée"
        state.delete(); known.remove(name); slowdown.remove(name); tried.remove(name)
        log("$name : mise à la corbeille"); tell(listOf(name))
        null
    }
    /** Assembler et supprimer ne se croisent jamais. */
    private val files = Any()

    // ------------------------------------------------------------------ inventaire

    /** Un morceau reçu ; position et durée en microsecondes. [files] : l'original, puis les autres contenus reçus ensuite sous le même nom. */
    private class Piece(val index: Int, val files: List<File>, val sha: String?, var startUs: Long?, var durationUs: Long,
                        /** Empreinte notée à l'arrivée, si le morceau est arrivé AVANT que le manifeste ne l'annonce : il fait alors foi. */
                        val trusted: String?) {
        val file get() = files[0]
        val locked = file.name.endsWith(".age")
        /** Position dans la prise, estimée si le manifeste ne la donne pas. */
        var at = 0L
        val end get() = at + durationUs
        var plain: File? = null
        /** Autre contenu, arrivé ensuite sous le même nom, et qui est, lui, conforme au manifeste. */
        var rival: File? = null
        var verified = false
    }
    private class Whole(val file: File, val sha: String)
    /** Une suite de morceaux (HD ou légère) et ce que son manifeste en dit. [late] : morceaux inconnus, arrivés après la fin annoncée. */
    private class Track(val pieces: List<Piece>, val late: List<Piece>, val expected: Int, val finished: Boolean, val whole: List<Whole>?, /** Annoncée comme chiffrée par le téléphone. */ val sealed: Boolean = false,
                        /** Place de chaque morceau annoncé, arrivé ou non : début et fin, en microsecondes. */ val spans: List<LongRange> = emptyList(),
                        /** Empreintes enchaînées de la liste, une par morceau annoncé : la dernière dépend de tous les morceaux d'avant. */ val chains: List<String> = emptyList()) {
        /** Ce que la liste annonce aujourd'hui. */
        fun announced() = Announced(chains.size, chains.lastOrNull().orEmpty(), (spans.lastOrNull()?.last ?: 0) / 1000)
        /** Cette liste commence-t-elle par ce qui était annoncé alors ? */
        fun continues(a: Announced) = a.count > 0 && chains.getOrNull(a.count - 1) == a.chain
        /** Tout est arrivé et le téléphone a annoncé la fin. */
        val complete get() = finished && expected > 0 && pieces.count { it.sha != null } == expected
        val missing get() = expected - pieces.count { it.sha != null }
        /**
         * Montre-t-elle tout ce que l'autre annonce, à une seconde près ? Une copie légère arrêtée en route ne passe pas pour toute la prise. Les deux
         * ne sont pas coupées à l'image près : moins d'une demi-seconde par morceau n'est pas un manque, même mille fois (même règle sur le téléphone).
         */
        fun shows(other: Track): Boolean {
            var i = 0; var missing = 0L
            for (o in other.spans) {
                while (i < spans.size && spans[i].last <= o.first) i++
                var j = i; var seen = 0L
                while (j < spans.size && spans[j].first < o.last) { seen += minOf(spans[j].last, o.last) - maxOf(spans[j].first, o.first); j++ }
                (o.last - o.first - seen).let { if (it > 500_000) missing += it }
            }
            return missing <= 1_000_000
        }
        /** Ajoutée après la fin de la prise, sans avoir jamais été annoncée pendant : rien ne dit qu'elle en fait partie. */
        fun foreign() = Track(emptyList(), pieces + late, 0, false, null)
    }

    /** Inventaire du dossier [sub] de la prise, d'après le manifeste [manifest] (chemins relatifs à la prise). */
    private fun track(dir: File, manifest: String, sub: String, journal: Journal, wholes: Boolean): Track {
        val j = Manifests.read(File(dir, manifest))
        val segs = j?.optJSONArray("segments"); val whole = j?.optJSONArray("complete")
        val listed = HashMap<String, Pair<Int, JSONObject>>(); val prefix = if ('/' in manifest) "" else "$sub/" // même règle que le rapport de preuve
        for (i in 0 until (segs?.length() ?: 0)) segs!!.optJSONObject(i)?.let { e -> e.optString("file").takeIf { Manifests.isPiece(it, prefix) }?.let { listed.putIfAbsent(it.removePrefix(prefix), i to e) } }
        val spans = listed.values.map { (_, e) -> e.optLong("startUs").coerceIn(0, MAX_US).let { it..it + e.optLong("durationMs").coerceIn(0, MAX_US / 1000) * 1000 } }.sortedBy { it.first }
        val closed = j?.has("finishedAtMs") == true
        val late = ArrayList<Piece>(); val pieces = ArrayList<Piece>()
        File(dir, sub).listFiles().orEmpty().mapNotNull { f -> PIECE.matchEntire(f.name)?.let { m -> m.groupValues[1].toInt() to f } }
            .groupBy({ it.first }, { it.second }).toSortedMap().forEach { (n, l) ->
                // Le premier arrivé d'abord : un morceau en clair envoyé après l'original chiffré ne passe pas devant lui.
                val files = l.sortedWith(compareBy({ Receiver.OTHER in it.name }, { journal.rank("$sub/${it.name}") }, { it.name })).take(20)
                val path = "$sub/${files[0].name}"
                val (i, e) = listed["seg_" + files[0].name.substringAfter("seg_").substringBefore('.') + ".mp4"] ?: (-1 to null)
                val p = Piece(n, files, e?.optString("sha256")?.takeIf { it.length == 64 }, if (e?.has("startUs") == true) e.optLong("startUs").takeIf { it in 0..MAX_US } else null,
                    (e?.optLong("durationMs") ?: 0).coerceIn(0, MAX_US / 1000) * 1000 + if (e != null) FRAME_US else 0, if (e == null) null else journal.arrivedBeforeAnnounced(path, manifest, i))
                if (closed && e == null && !journal.arrivedBeforeEnd(path, manifest)) late += p else pieces += p
            }
        for (list in listOf(pieces, late)) {
            // Position des morceaux sans repère (manifeste pas encore arrivé, ancienne version de l'app) : à la suite, trous compris.
            val typical = (list.ifEmpty { pieces }).map { it.durationUs }.filter { it > 0 }.sorted().let { if (it.isEmpty()) 0L else it[it.size / 2] }
            list.forEachIndexed { i, p ->
                if (p.durationUs <= 0) p.durationUs = runCatching { if (p.locked) typical else Mp4Join.probe(p.file).durationMs.coerceIn(0, MAX_US / 1000) * 1000 }.getOrDefault(typical)
                val each = if (typical > 0) typical else p.durationUs // aucun n'est annoncé : sans cela, le cinquième passerait pour le tout début
                val prev = list.getOrNull(i - 1)
                p.startUs?.let { if (prev != null && it < prev.at) p.startUs = null } // un faux morceau ajouté à la suite ne peut pas se glisser au milieu de la vidéo
                p.at = p.startUs ?: if (prev == null) (p.index - 1) * each else prev.end + (p.index - prev.index - 1) * each
            }
        }
        // Fichier complet déjà recollé par le téléphone (dossier copié d'un NAS).
        val w = if (!wholes || whole == null || whole.length() == 0) null else (0 until whole.length()).map { whole.optJSONObject(it) ?: JSONObject() }.map { c ->
            val n = c.optString("file").substringAfterLast('/')
            listOf(File(dir, n), File(dir, "$n.age")).firstOrNull { it.isFile }?.let { Whole(it, c.optString("sha256")) }
        }.let { l -> if (l.any { it == null }) null else l.filterNotNull() }
        val chains = (0 until (segs?.length() ?: 0)).map { segs!!.optJSONObject(it)?.optString("chain").orEmpty() }
        return Track(pieces, late, listed.size, closed || (whole?.length() ?: 0) > 0, w, j?.optString("encrypted")?.startsWith("age") == true, spans, chains)
    }

    // ------------------------------------------------------------------ décision et assemblage

    /** Examine une prise et l'assemble si c'est le moment. Renvoie son état. */
    fun process(name: String, force: Boolean = false): Recording? {
        val dir = File(root, name)
        if (!dir.isDirectory || name.startsWith(".")) { known.remove(name); return null }
        val journal = Journal(dir)
        val lightDir = Manifests.lightDir(dir)
        val head = Manifests.read(File(dir, "manifest.json"))
        val hd = track(dir, "manifest.json", "morceaux", journal, wholes = true)
        val light = track(dir, "$lightDir/manifest.json", lightDir, journal, wholes = false)
            .let { if (Manifests.foreign(head, journal, "light", "$lightDir/")) it.foreign() else it }
        val front = track(dir, "manifest-avant.json", "morceaux-avant", journal, wholes = true)
            .let { if (Manifests.foreign(head, journal, "avant", "morceaux-avant/", "manifest-avant.")) it.foreign() else it }
        val tracks = listOf(hd, light, front)
        val files = tracks.flatMap { t -> (t.pieces + t.late).flatMap { it.files } + t.whole.orEmpty().map { it.file } }
        if (files.isEmpty()) { known.remove(name); return null }
        val last = files.maxOf { it.lastModified() }
        val received = maxOf(hd.pieces.lastOrNull()?.end ?: 0, light.pieces.lastOrNull()?.end ?: 0) / 1000
        // Le fichier complet du téléphone sert pour un dossier copié d'un NAS. Reçu ici, seulement si aucun morceau n'est là : un faux pourrait remplacer ce qui est déjà arrivé.
        // Ne pas chercher à deviner, d'après son absence du journal, qu'il a été copié à la main par le propriétaire : un voleur obtient la même chose
        // en jouant sur les majuscules (Windows, Mac) ou sur l'instant où le journal est lu.
        fun whole(t: Track) = t.whole?.takeIf { !t.complete && (journal.empty || tracks.all { x -> x.pieces.isEmpty() }) }
        // « Renvoyer » vers un ordinateur qui n'avait qu'un bout de la prise. Un voleur peut en faire autant : elle reste avec les morceaux, mais on le dit.
        val sentWhole = !hd.complete && whole(hd) == null && File(dir, "$name.mp4").isFile
        fun rec(state: State, said: String, videos: List<File> = emptyList(), durationMs: Long = received) =
            Recording(name, dir, state, videos, said + if (sentWhole && state != State.RECEIVING && state != State.WORKING) WHOLE_TEXT else "", durationMs, hd.pieces.size, last, needsKey = state == State.LOCKED || (Saved.read(File(stateDir, "$name.json"))?.sealed ?: 0) > 0).also { known[name] = it }

        val hdReady = (hd.complete || whole(hd) != null) && (front.expected == 0 && front.pieces.isEmpty() || front.complete || whole(front) != null)
        val wait = maxOf(idleMs, (slowdown[name] ?: 0) * 10)
        val idle = (clock() - last).let { it >= wait || it < -60_000 } // heure du téléphone ou du PC déréglée : ne pas attendre pour toujours
        // Rien de la haute qualité n'est encore annoncé : sa liste est sans doute en route, et c'est elle qui permettra de remplacer la copie légère.
        val lightReady = light.complete && (hd.finished && light.shows(hd) || hd.expected == 0 && idle)

        val note = File(stateDir, "$name.json"); val signature = signature(files, hd, light, front)
        val saved = Saved.read(note)?.let { s -> if (s.signature == signature) tidy(s).also { if (it !== s) it.rewrite(note) } else s }
        val newKey = saved != null && saved.sealed > 0 && identities.any { it !in tried[name].orEmpty() }
        if (saved != null && saved.signature == signature && !force && !newKey) {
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
        // La vidéo principale déjà faite, et la copie légère qui n'en contient rien : elle ira à côté, sans prendre sa place.
        val held = ready?.outputs?.firstOrNull()?.uses.orEmpty()
        val stays = held.isNotEmpty() && !contents(light, lightDir, journal).containsAll(held)
        val mode = when {
            hdReady -> Mode.HD
            force -> Mode.REST // demande de l'utilisateur : le meilleur de ce qui est arrivé, tout de suite
            // « Utiliser la HD déjà arrivée » : ne pas revenir à la version légère au morceau suivant.
            lightReady && ready?.state == State.PARTIAL && ready.durationMs >= received - 1000 -> if (idle) Mode.REST else return keep(ready)
            lightReady && stays -> if (idle) Mode.REST else return keep(ready!!)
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
        // C'est le premier fichier arrivé qui dit si la prise est chiffrée : un fichier ajouté ensuite ne peut ni la bloquer, ni passer pour elle.
        val encrypted = files.minWith(compareBy({ journal.rank(it.relativeTo(dir).invariantSeparatorsPath) }, { it.name })).let { ".mp4.age" in it.name }
        if (encrypted && identities.isEmpty())
            return if (ready?.state == State.COMPLETE) keep(ready) else rec(State.LOCKED, "Vidéo chiffrée : entrez votre clé de secours pour l'assembler.", previous)
        val here = contents(hd, "morceaux", journal) + contents(light, lightDir, journal) + contents(front, "morceaux-avant", journal)
        return assemble(name, Plan(mode, hd, light, front, whole(hd), whole(front), encrypted, journal, held, here), saved, ready, signature, ::rec)
    }

    /** Rien n'est arrivé depuis cette fiche : ce qui a disparu à côté de la vidéo, ou devait encore partir, n'y a plus sa place. */
    private fun tidy(s: Saved): Saved {
        fun there(o: Saved.Out) = File(videosDir, o.name).isFile
        // À côté d'une vidéo dont le contenu est inconnu (version 1.5.0), « arrivee ensuite » est la bonne : disparue, elle doit pouvoir être refaite.
        val good = s.outputs.firstOrNull()?.uses.isNullOrEmpty() && s.outputs.any { LATER.removeSuffix(".mp4") in it.name && !there(it) }
        val out = if (!good && s.outputs.any { it.beside && !there(it) } && there(s.outputs[0])) s.outputs.filter { !it.beside || there(it) } else s.outputs
        val left = s.pending.filter { o -> out.none { it.name == o.name } && File(videosDir, o.name).let { it.isFile && it.length() == o.size && !remove(it) } }
        return if (out.size == s.outputs.size && left.size == s.pending.size) s else s.copy(outputs = out, pending = left)
    }

    /** Empreintes des morceaux présents, telles qu'annoncées ou notées à l'arrivée. */
    private fun contents(t: Track, sub: String, journal: Journal): Set<String> =
        (t.pieces + t.late).flatMap { listOfNotNull(it.sha, journal.sha("$sub/${it.file.name}")) }.toSet()

    private fun lightText(hd: Track) = "Vidéo complète en version légère" +
        if (hd.expected > 0) " ; la haute qualité la remplacera dès qu'elle sera arrivée en entier (${hd.expected - hd.missing} morceaux sur ${hd.expected})." else "."

    private enum class Mode { HD, LIGHT, REST }

    private class Plan(val mode: Mode, val hd: Track, val light: Track, val front: Track, val whole: List<Whole>?, val frontWhole: List<Whole>?, val encrypted: Boolean, val journal: Journal,
                       /** Contenu de la vidéo principale déjà faite, et de tout ce qui est dans le dossier. */ val held: Set<String>, val here: Set<String>)

    /** [sealed] : morceaux chiffrés qu'aucune clé saisie n'ouvre ; [opened] : morceaux déchiffrés. */
    private class Notes { val contested = ArrayList<String>(); var rivals = 0; var clear = 0; var unproven = 0; var bad = 0; var unsigned = 0; var disputed = 0; var checked = 0; var fromLight = 0; var gaps = 0; var sealed = 0; /** Vidéo rangée à côté de la principale. */ var aside: String? = null; var lightFirst = false; var opened = 0; val late = ArrayList<String>() }

    private fun assemble(name: String, plan: Plan, saved: Saved?, ready: Saved?, signature: String, rec: (State, String, List<File>, Long) -> Recording): Recording {
        val hd = plan.hd; val light = plan.light; val front = plan.front
        val t0 = System.nanoTime(); val keys = identities
        val out = videosDir.apply { mkdirs() }
        val work = File(out, WORK + name).apply { deleteRecursively(); mkdirs() }
        try {
            val previous = saved?.outputs.orEmpty().map { File(out, it.name) }.filter { it.isFile }
            // Vidéo ouverte dans un lecteur (Windows interdit alors de la remplacer) : le savoir avant de travailler pour rien.
            (previous + saved?.pending.orEmpty().map { File(out, it.name) }.filter { it.isFile }).firstOrNull { f -> runCatching { java.io.RandomAccessFile(f, "rw").close() }.isFailure }?.let { throw busy(it) }
            val used = listOf(hd, light, front).flatMap { t -> (t.pieces + t.late).map { it.file } + t.whole.orEmpty().map { it.file } }
            val need = used.sumOf { it.length() * if (it.name.endsWith(".age")) 2 else 1 } + 300L * 1024 * 1024
            if (out.usableSpace < need) throw IOException("espace disque insuffisant, il faut environ ${need / 1_000_000_000 + 1} Go libres")
            rec(State.WORKING, "Assemblage en cours…", previous, saved?.durationMs ?: 0)
            var notes = Notes(); var step = 0; val steps = hd.pieces.size + front.pieces.size + 1
            fun tick() { step++; if (step % 10 == 0) known.computeIfPresent(name) { _, r -> r.copy(progress = (step.toFloat() / steps).coerceAtMost(1f) * 0.6f) } }
            val results = ArrayList<Mp4Join.Output>(); val aside = ArrayList<Mp4Join.Output>()
            /** Empreinte de chaque morceau ouvert, et contenu de chaque vidéo faite. */
            val shas = HashMap<File, String>(); val contents = HashMap<File, Set<String>>(); val small = HashSet<String>()

            val sealedByPhone = plan.encrypted || hd.sealed || light.sealed || front.sealed
            /** Morceau prêt à être recollé : empreinte contrôlée, déchiffré si besoin, lisible. Sinon faux, et compté. */
            fun usable(p: Piece, tag: String): Boolean {
                tick(); var sealed = false
                for ((i, f) in p.files.withIndex()) {
                    val (plain, sha) = open(f, File(work, "$tag-${p.index}-$i.mp4")) { sealed = true } ?: continue
                    val match = p.sha == null || p.sha == sha
                    // Contredit par un manifeste arrivé après lui : c'est le manifeste qui est suspect, si le morceau n'a pas changé depuis son arrivée.
                    val kept = !match && i == 0 && p.trusted != null && p.trusted == (if (p.locked) sha256(f) else sha)
                    if (!match && !kept || !playable(plain, p.durationUs.takeIf { match && p.sha != null })) continue
                    if (kept) p.rival = p.files.drop(1).filter { (".mp4.age" in it.name) == p.locked }.withIndex().firstNotNullOfOrNull { (k, o) ->
                        open(o, File(work, "$tag-${p.index}-rival-$k.mp4")) {}?.takeIf { it.second == p.sha && playable(it.first) }?.first
                    }?.also { notes.rivals++ }
                    if (sealedByPhone && ".mp4.age" !in f.name) notes.clear++
                    if (kept) notes.disputed++ else if (p.sha == null) notes.unsigned++ else { notes.checked++; p.verified = true }
                    if (plain !== f) notes.opened++
                    p.plain = plain; shas[plain] = sha; p.rival?.let { shas[it] = p.sha!! }; if (tag.startsWith("leger")) small += sha
                    return true
                }
                if (sealed) notes.sealed++ else notes.bad++
                return false
            }
            /** Vrai si tout a été recollé. Un morceau qui fait échouer l'assemblage est écarté, au lieu de bloquer tous les autres. */
            fun join(pieces: List<Mp4Join.Piece>, file: String, into: ArrayList<Mp4Join.Output> = results): Boolean {
                val base = known[name]?.progress ?: 0.6f
                fun once(l: List<Mp4Join.Piece>, f: String) = Mp4Join.join(l, File(work, f)) { i, n -> known.computeIfPresent(name) { _, r -> r.copy(progress = base + (1 - base) * i / n) } }
                    .onEach { o -> contents[o.file] = l.mapNotNull { shas[it.file] }.toSet() }
                try { into += once(pieces, file); return true } catch (e: InterruptedException) { throw e } catch (e: Throwable) {
                    if (e is Error && e !is OutOfMemoryError) throw e // mémoire remplie par un piège : à écarter comme les autres
                    if (work.usableSpace < 200L * 1024 * 1024) throw e // ce n'est pas un morceau
                    fun works(l: List<Mp4Join.Piece>) = try { once(l, "essai.mp4"); true } catch (x: InterruptedException) { throw x } catch (x: Exception) { false } catch (x: OutOfMemoryError) { false }
                    val sound = joinable(pieces.filter { works(listOf(it)) }, ::works)
                    if (sound.isEmpty()) throw e
                    into += once(sound, file); notes.bad += pieces.size - sound.size; return false
                }
            }
            /** Ce qui manque du morceau léger [l] dans [hd], en microsecondes. */
            fun missing(l: Piece, hd: List<Piece>) = l.durationUs - hd.sumOf { (minOf(it.end, l.end) - maxOf(it.at, l.at)).coerceAtLeast(0) }
            /** Morceaux de la version légère qui montrent un passage absent de [hd]. */
            fun extra(hd: List<Piece>, light: List<Piece>) = light.filter { missing(it, hd) > 300_000 }
            /** Recolle une caméra ; renvoie la qualité obtenue, ou null si rien n'est utilisable. */
            fun camera(t: Track, whole: List<Whole>?, fallback: Track?, file: String, mode: Mode): State? {
                if (whole != null) {
                    val parts = whole.mapIndexed { i, x -> open(x.file, File(work, "entier-$i.mp4")) { notes.sealed++ }?.takeIf { x.sha.isEmpty() || it.second == x.sha }?.first }
                    if (parts.isNotEmpty() && parts.all { it != null && runCatching { Mp4Join.probe(it) }.isSuccess }) {
                        whole.indices.forEach { i -> if (parts[i] !== whole[i].file) notes.opened++; shas[parts[i]!!] = whole[i].sha.ifEmpty { sha256(parts[i]!!) } }
                        whole.forEach { if (it.sha.length == 64) notes.checked++ else notes.unproven++ }; return if (join(parts.map { Mp4Join.Piece(it!!) }, file)) State.COMPLETE else State.PARTIAL
                    }
                }
                val lights = fallback?.pieces.orEmpty()
                if (mode == Mode.LIGHT) lights.filter { usable(it, "leger") }.let { l ->
                    if (l.isEmpty()) return@let
                    val all = join(l.map { Mp4Join.Piece(it.plain!!, it.startUs) }, file)
                    // Déjà arrivée en partie, la haute qualité reste visible à côté : une copie légère venue après elle ne la fait pas disparaître.
                    val high = t.pieces.filter { usable(it, "hd") }; val second = file.removeSuffix(".mp4") + HD_ASIDE
                    if (high.isNotEmpty()) try { join(high.map { Mp4Join.Piece(it.plain!!, it.startUs) }, second, aside); notes.aside = second; notes.lightFirst = true }
                        catch (e: InterruptedException) { throw e } catch (e: Exception) { log("$name : haute qualité arrivée en partie, illisible (${e.message})") }
                    return if (all) State.LIGHT else State.PARTIAL
                }
                val good = t.pieces.filter { usable(it, "hd") }
                // Haute qualité annoncée comme terminée : la version légère, arrivée avant cette annonce, peut aller plus loin (fin annoncée trop tôt par un tiers).
                val full = t.complete && good.size == t.pieces.size && good.all { it.verified }
                val allowed = if (full) lights.filter { !plan.journal.arrivedAfterEnd("${it.file.parentFile.name}/${it.file.name}") } else lights
                val more = extra(good, allowed).let { l -> if (full && l.sumOf { missing(it, good) } <= 1_000_000) emptyList() else l } // les deux versions ne s'arrêtent pas à l'image près
                    .filter { usable(it, "leger") }.toSet()
                if (good.isEmpty() && more.isEmpty()) return null
                fun ready(l: List<Piece>) = l.map { Mp4Join.Piece(it.plain!!, it.startUs) }
                notes.fromLight += more.size
                // La vidéo déjà faite garde sa place : si elle vient de la copie légère, et d'elle seule, la haute qualité encore incomplète va à côté.
                fun holds(l: List<Piece>) = l.mapNotNull { p -> p.plain?.let { shas[it] } }.toSet().containsAll(plan.held)
                val fixed = plan.held.isNotEmpty() && t === hd && !full
                val lightStays = fixed && !holds(good) && lights.flatMap { listOfNotNull(it.sha, plan.journal.sha("${it.file.parentFile.name}/${it.file.name}")) }.toSet().containsAll(plan.held)
                if (more.isEmpty() && !lightStays) return if (join(ready(good), file) && full) State.COMPLETE else State.PARTIAL
                // Deux définitions d'image ne tiennent pas dans une seule vidéo sans réencoder. Une seule vidéo principale, donc : la version qui montre
                // le plus de la prise, d'un bout à l'autre. L'autre à côté, si elle existe : rien n'est perdu.
                val light = allowed.filter { it in more || usable(it, "leger") }
                if (good.isEmpty() || light.isEmpty()) { join(ready(good + light), file); return State.PARTIAL } // l'une des deux est illisible
                // Même quand sa fin est annoncée : un voleur peut le faire à la place du téléphone.
                val highStays = plan.held.isNotEmpty() && t === hd && holds(good)
                notes.lightFirst = lightStays || !highStays && lightIsMain(light.sumOf { it.durationUs }, good.sumOf { it.durationUs })
                val second = file.removeSuffix(".mp4") + if (notes.lightFirst) HD_ASIDE else LIGHT_ASIDE
                join(ready(if (notes.lightFirst) light else good), file); join(ready(if (notes.lightFirst) good else light), second, aside); notes.aside = second
                return State.PARTIAL
            }
            /** Morceaux inconnus arrivés après la fin annoncée : à part, pour ne rien perdre et ne rien mélanger. */
            fun leftovers(t: Track, fallback: Track?, file: String) {
                val main = notes; notes = Notes() // ces morceaux ne comptent pas dans le bilan de la vidéo
                try {
                    val first = t.late.filter { usable(it, "suite") }
                    val chosen = (first + extra(first, fallback?.late.orEmpty()).filter { usable(it, "suite-legere") }).sortedBy { it.at }
                    if (chosen.isNotEmpty()) { join(chosen.map { Mp4Join.Piece(it.plain!!) }, file); main.late += file }
                } catch (e: InterruptedException) { throw e } catch (e: Exception) { log("$name : morceaux inconnus illisibles, laissés de côté (${e.message})") } // jamais au détriment de la vraie vidéo
                finally { notes = main }
            }

            val q = camera(hd, plan.whole, light, "$name.mp4", plan.mode)
            if (plan.encrypted && notes.opened == 0 && notes.sealed > 0) return rec(State.LOCKED, "Cette vidéo est chiffrée avec une autre clé de secours.", previous, saved?.durationMs ?: 0)
            if (q == null && front.pieces.isEmpty() && listOf(hd, light, front).all { it.late.isEmpty() }) throw IOException("aucun morceau utilisable")
            val main = results.sumOf { it.durationMs }
            results += aside
            /** Deux contenus pour un même morceau : le premier arrivé, et celui que le manifeste annonce. Rien ne dit d'ici lequel est vrai : les deux vidéos sont gardées. */
            fun contested(t: Track, file: String) {
                if (t.pieces.none { it.rival != null }) return
                try { join(t.pieces.filter { it.plain != null }.map { Mp4Join.Piece(it.rival ?: it.plain!!, it.startUs) }, file, into = aside.also { it.clear() }); results += aside; notes.contested += file }
                catch (e: InterruptedException) { throw e } catch (e: Exception) { log("$name : version contestée illisible, laissée de côté (${e.message})") }
            }
            contested(if (hd.pieces.any { it.plain != null }) hd else light, "$name$CONTESTED")
            val qf = if (front.pieces.isNotEmpty() || plan.frontWhole != null) camera(front, plan.frontWhole, null, "$name - camera avant.mp4", Mode.REST) ?: State.PARTIAL else null
            contested(front, "$name - camera avant, version contestee.mp4")
            leftovers(hd, light, "$name - suite non verifiee.mp4"); leftovers(front, null, "$name - camera avant, suite non verifiee.mp4")
            notes.gaps = results.sumOf { it.gaps }
            val state = if (q == null || q == State.COMPLETE && qf != null && qf != State.COMPLETE) State.PARTIAL else q
            // Des morceaux ont été abîmés depuis le dernier assemblage : la vidéo déjà faite reste la meilleure.
            if (ready != null && (ready.state == State.COMPLETE && state != State.COMPLETE || main < ready.durationMs - 1000)) {
                // Le noter : sinon ce travail inutile recommencerait à chaque passage.
                ready.copy(signature = signature, pending = emptyList()).write(File(stateDir, "$name.json"), notes); tried[name] = keys
                return rec(ready.state, ready.detail, previous, ready.durationMs)
            }
            val made = results.map { o -> contents[o.file].orEmpty().let { c -> Made(o.file, c, o.durationMs, c.isNotEmpty() && small.containsAll(c)) } }
            // Ce que la liste de la haute qualité annonçait quand cette copie légère a été faite. Prolongée, elle garde l'annonce d'alors : la suite de la liste
            // peut venir d'un voleur.
            for (m in made) if (m.light) m.announced = saved?.outputs.orEmpty().filter { it.announced != null && !it.uses.isNullOrEmpty() && m.uses.containsAll(it.uses) }.map { it.announced!! }.minByOrNull { it.count } ?: hd.announced()
            // Rien ne relie un fichier entier aux morceaux de la liste : envoyé seul, il ne prouve pas contenir la copie légère.
            val done = publish(name, made, saved, if (q == State.COMPLETE && plan.whole == null) hd else null, plan.here)
            // Faite par une version d'avant, qui ne notait pas son contenu : rien de suspect, mais rien ne permet non plus de la remplacer.
            val unknown = done.later != null && saved?.outputs?.first()?.uses.isNullOrEmpty()
            val sure = if (unknown) detail(state, notes, hd, light, results, done.beside) + " Cette vidéo est dans « ${done.later} ». L'autre a été faite par une version précédente du logiciel : elle est gardée telle quelle. Si les deux ne montrent pas la même chose, fiez-vous à « ${done.outputs.first().name} »."
                else if (done.later == null) detail(state, notes, hd, light, results, done.beside) else saved!!.detail.substringBefore(LATER_TEXT) + LATER_TEXT + " Leur vidéo est à part, dans « ${done.later} » : à regarder avec prudence."
            val kept = saved?.takeIf { done.later != null && !unknown }
            val note = Saved(signature, kept?.state ?: state, sure, kept?.durationMs ?: main, done.outputs, listOf(hd, light, front).map { it.pieces.size }, listOf(hd, light, front).sumOf { it.late.size },
                pending = done.stuck)
            note.write(File(stateDir.apply { mkdirs() }, "$name.json"), notes)
            tried[name] = keys // seulement une fois la vidéo faite : ouverte dans un lecteur, ou disque plein, la même clé doit resservir
            slowdown[name] = (System.nanoTime() - t0) / 1_000_000
            log("$name : ${done.outputs.size.let { if (it == 1) "vidéo assemblée" else "$it vidéos assemblées" }} (${span(note.durationMs)}). $sure")
            return rec(note.state, sure, done.outputs.map { File(out, it.name) }, note.durationMs)
        } finally { work.deleteRecursively() }
    }

    /** Vidéo en clair (déchiffrée au besoin vers [tmp]) et son empreinte. Null si le contenu chiffré a été altéré, ou si aucune clé ne l'ouvre ([sealed]). */
    private fun open(f: File, tmp: File, sealed: () -> Unit): Pair<File, String>? {
        if (".mp4.age" !in f.name) return f to sha256(f)
        val md = MessageDigest.getInstance("SHA-256")
        var wrong = 0
        for (id in identities) {
            md.reset()
            try { tmp.outputStream().buffered().use { o -> DigestOutputStream(o, md).use { d -> f.inputStream().buffered().use { Age.decrypt(it, d, id) } } }; return tmp to hex(md) }
            catch (e: Age.WrongKeyException) { wrong++ }
            catch (e: IOException) { throw e } // disque : à signaler, pas à confondre avec un morceau abîmé
            catch (e: Exception) { break }     // contenu altéré : le chiffrement le détecte
            catch (e: OutOfMemoryError) { break } // piégé pour remplir la mémoire : un morceau perdu, pas toute la vidéo
        }
        tmp.delete(); if (wrong == identities.size) sealed()
        return null
    }

    /**
     * Lisible, et d'une durée possible : l'app coupe toutes les quelques secondes, un morceau qui annonce des heures est un piège. Certains téléphones
     * ne savent pourtant pas couper : un morceau long est gardé si le manifeste lui donne bien cette durée ([announcedUs]) et s'il pèse assez pour elle.
     */
    private fun playable(f: File, announcedUs: Long? = null) = runCatching { Mp4Join.probe(f) }.getOrNull()?.let { i ->
        val ms = i.durationMs
        // Pièges : un début bien avant zéro repousserait la vraie vidéo de plusieurs heures ; des millions d'images en une seconde rempliraient la mémoire.
        i.startMs >= -MAX_EARLY_MS && i.videoSamples + i.audioSamples.toLong() <= MAX_PER_S * (ms / 1000 + 1) &&
            (ms <= MAX_PIECE_MS || announcedUs != null && Math.abs(ms - announcedUs / 1000) < 2_000 && f.length() >= ms * 5)
    } == true

    private fun hex(md: MessageDigest) = md.digest().joinToString("") { "%02x".format(it) }
    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return hex(md)
    }

    private fun detail(state: State, n: Notes, hd: Track, light: Track, outs: List<Mp4Join.Output>, beside: List<String>): String = buildString {
        append(when (state) {
            State.COMPLETE -> if (n.unproven > 0) "Vidéo complète d'après le téléphone, mais sans empreinte pour la contrôler." else "Vidéo complète, empreintes vérifiées."
            State.LIGHT -> lightText(hd)
            else -> if (hd.complete && n.fromLight > 0) "La haute qualité, annoncée comme terminée, ne montre pas toute la prise."
                else if (hd.finished) "Vidéo incomplète" + (if (hd.missing > 0) " : ${hd.missing} morceau(x) sur ${hd.expected} pas encore arrivé(s)." else ".")
                else "Enregistrement interrompu ou téléphone hors réseau : tout ce qui est arrivé est assemblé, la suite sera ajoutée si elle arrive."
        })
        n.aside?.let {
            append(if (n.lightFirst) " La vidéo est en version légère, celle qui montre le plus ; les passages arrivés en haute qualité sont à côté, dans « $it »."
                else " ${n.fromLight} passage(s) manquent en haute qualité ; ils sont dans la version légère, à côté : « $it ».")
        } ?: if (state != State.LIGHT && n.fromLight > 0) append(" Vidéo en version légère : la haute qualité n'est pas arrivée.") else Unit
        // À dire toujours : une vidéo qui saute des secondes sans prévenir ne vaudrait rien comme preuve.
        val holes = outs.filter { it.gaps > 0 && n.late.none { l -> it.file.name == l } }
        if (holes.isNotEmpty()) append(" La vidéo saute ${holes.sumOf { it.gaps }} passage(s), ${span(holes.sumOf { it.gapMs })} en tout : ${if (state == State.COMPLETE) "le téléphone n'a rien filmé à ces moments-là." else "non filmé(s), ou pas arrivé(s)."}")
        if (n.bad > 0) append(" Attention : ${n.bad} morceau(x) abîmé(s), modifié(s) ou d'une durée impossible, écarté(s).")
        if (n.sealed > 0) append(if (identities.isEmpty()) " ${n.sealed} morceau(x) chiffré(s) : entrez votre clé de secours pour les ajouter." else " ${n.sealed} morceau(x) chiffré(s) avec une autre clé, laissé(s) de côté.")
        if (n.disputed > 0) append(" Attention : ${n.disputed} morceau(x) contredit(s) par un manifeste arrivé après eux ; gardé(s), car inchangé(s) depuis leur arrivée ici.")
        if (n.contested.isNotEmpty()) append(" ${n.rivals} de ces morceaux existent en deux versions : rien ne dit d'ici laquelle est vraie ; l'autre, celle que le manifeste annonce, est dans « ${n.contested.joinToString(" » et « ")} ».")
        if (n.clear > 0) append(" Attention : ${n.clear} morceau(x) arrivé(s) en clair, alors que cette prise est chiffrée : ils ne viennent peut-être pas de votre téléphone.")
        if (n.unsigned > 0) append(" ${n.unsigned} morceau(x) sans empreinte de contrôle (" + (if (hd.finished) "absent(s) du manifeste final)." else "manifeste pas encore arrivé)."))
        if (n.late.isNotEmpty()) append(" Attention : des morceaux inconnus sont arrivés après la fin de la prise ; ils sont à part, dans « ${n.late.joinToString(" » et « ")} ».")
        if (beside.isNotEmpty()) append(" Ce que la nouvelle vidéo ne prouve pas contenir est gardé à côté, dans « ${beside.joinToString(" » et « ")} ».")
        if (outs.size > 1 && state == State.COMPLETE && outs.none { it.file.name.contains("camera avant") || it.file.name.contains("suite non") || it.file.name.contains("contestee") }) append(" En ${outs.size} parties : la caméra a été changée pendant la prise.")
    }

    /** Une vidéo tout juste faite : son contenu ([uses], empreintes des morceaux), sa durée, et si elle vient de la copie légère. */
    private class Made(val file: File, val uses: Set<String>, val ms: Long, val light: Boolean) { var announced: Announced? = null }
    /** [later] : nom donné à la nouvelle vidéo quand l'ancienne garde le sien. [beside] : anciennes vidéos gardées à côté de la nouvelle. [stuck] : à supprimer, mais retenues par un lecteur. */
    private class Published(val outputs: List<Saved.Out>, val later: String?, val beside: List<String>, val stuck: List<Saved.Out>)
    /** Supprime une vidéo que nous avons faite. Faux si elle est retenue par un lecteur (Windows). */
    internal var remove: (File) -> Boolean = File::delete

    /**
     * Met les nouvelles vidéos en place, sans jamais toucher à un fichier que l'utilisateur a modifié ou ajouté.
     *
     * Une ancienne vidéo n'est remplacée ou retirée que si les nouvelles contiennent tous ses morceaux, ou, pour une copie légère, si la haute qualité
     * entière ([complete]) montre ce passage et l'annonçait déjà avant la coupure. Sinon elle reste : un téléphone saisi, ou un dossier effacé puis
     * recréé sous le même nom, ne doit pas pouvoir faire disparaître la vraie vidéo. [here] : morceaux présents dans le dossier de la prise.
     *
     * Ce qui va être écrit est d'abord noté : après une coupure, ou si une partie est ouverte dans un lecteur, les fichiers déjà posés sont reconnus et non dupliqués.
     */
    private fun publish(name: String, made: List<Made>, saved: Saved?, complete: Track?, here: Set<String>): Published {
        val out = videosDir
        val ours = (saved?.outputs.orEmpty() + saved?.pending.orEmpty()).filter { File(out, it.name).let { f -> f.isFile && f.length() == it.size } }.distinctBy { it.name }
        val now = made.flatMap { it.uses }.toSet()
        /** Copie légère que la haute qualité entière prolonge : sa liste, telle qu'elle était alors, s'y retrouve. */
        fun better(o: Saved.Out) = o.light && complete != null && o.announced?.let(complete::continues) == true
        // Décidé avant de déplacer quoi que ce soit.
        val covered = ours.filter { o ->
            when {
                made.any { it.file.length() == o.size && sha256(it.file) == o.sha } -> true // la même, octet pour octet
                o.uses.isNullOrEmpty() -> false // contenu inconnu : rien ne prouve que la nouvelle le montre
                now.containsAll(o.uses) -> true
                else -> better(o) && o.announced!!.ms + SEAM_MS >= o.ms
            }
        }.toSet()
        val first = saved?.outputs?.firstOrNull()?.let { f -> ours.find { it.name == f.name } }
        val main = made.first()
        /** L'ancienne vidéo principale garde son nom. */
        val stays = first != null && first !in covered && !better(first)
        val taken = HashSet<String>()
        fun place(wanted: String): File {
            var dst = File(out, wanted); var i = 2
            // Remise à sa place par la personne après une suppression : inconnue d'ici, mais identique. C'est elle, pas une autre.
            fun same(f: File) = made.any { it.file.name == wanted && it.file.length() == f.length() && sha256(it.file) == sha256(f) }
            while (dst.name in taken || dst.exists() && !same(dst) && ours.find { it.name == dst.name }?.let { it !in covered || stays && it === first } != false) { dst = File(out, wanted.removeSuffix(".mp4") + " ($i).mp4"); i++ }
            taken += dst.name; return dst
        }
        // Copie légère d'avant la coupure, que la haute qualité ne prouve pas contenir : elle laisse son nom et passe à côté.
        val moved = first?.takeIf { !stays && it !in covered }?.let { it to place("$name$LIGHT_ASIDE") }
        fun target(m: Made): File = if (m === main && stays) place("$name$LATER")
            else if (m === main && moved != null) File(out, moved.first.name).also { taken += it.name } else place(m.file.name)
        val plan = made.map { it to target(it) }
        fun kept(o: Saved.Out, name: String = o.name) = Saved.Out(name, o.size, o.sha, o.uses, o.ms, o.light, older = o.uses == null || !here.containsAll(o.uses), announced = o.announced)
        val coming = plan.map { (m, dst) -> Saved.Out(dst.name, m.file.length(), null, m.uses, m.ms, m.light, announced = m.announced) } + listOfNotNull(moved?.let { (o, dst) -> kept(o, dst.name) })
        (saved ?: Saved("", State.PARTIAL, "", 0, emptyList(), emptyList(), 0)).copy(signature = "", pending = ours + coming).write(File(stateDir.apply { mkdirs() }, "$name.json"), Notes())
        moved?.let { (o, dst) -> val f = File(out, o.name); try { Files.move(f.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING) } catch (e: IOException) { throw busy(f) } }
        for ((m, dst) in plan) try { Files.move(m.file.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING) } catch (e: IOException) { throw busy(dst) }
        val done = plan.map { (m, dst) -> Saved.Out(dst.name, dst.length(), sha256(dst), m.uses, m.ms, m.light, announced = m.announced) }
        // Parties devenues inutiles (la haute qualité a tout remplacé) : seulement celles que nous avons créées, inchangées, et dont tout le contenu est ailleurs.
        val others = ours.filter { o -> o !== moved?.first && done.none { it.name == o.name } && File(out, o.name).let { it.isFile && it.length() == o.size } }
        val stuck = others.filter { it in covered && !(stays && it === first) }.filter { o -> File(out, o.name).let { !remove(it) && it.exists() } }
        val left = others.filter { it !in covered && it !== first }.map { kept(it) }
        val beside = listOfNotNull(moved?.let { (o, dst) -> kept(o, dst.name) }) + left
        return if (stays) Published(listOf(kept(first!!)) + done + left, done.first().name, emptyList(), stuck) else Published(done + beside, null, beside.map { it.name }, stuck)
    }

    private fun busy(f: File) = IOException("${f.name} est ouverte dans un autre logiciel : fermez-la, elle sera mise à jour toute seule")

    /** Change dès qu'un morceau, une fin de prise ou une clé arrive : c'est ce qui décide de refaire la vidéo. */
    private fun signature(files: List<File>, vararg t: Track): String {
        val md = MessageDigest.getInstance("SHA-256")
        files.sortedBy { it.path }.forEach { md.update("${it.parentFile.name}/${it.name}:${it.length()}:${it.lastModified()}\n".toByteArray()) }
        t.forEach { x -> md.update("${x.finished}:${x.expected}:${x.pieces.count { it.sha != null }}\n".toByteArray()) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Ce que la liste de la haute qualité annonçait : nombre de morceaux, empreinte enchaînée du dernier, durée. */
    private class Announced(val count: Int, val chain: String, val ms: Long)

    /** Mémoire d'un assemblage : ce qui a été utilisé et produit. */
    private data class Saved(val signature: String, val state: State, val detail: String, val durationMs: Long, val outputs: List<Out>, /** Morceaux présents alors : HD, légers, caméra avant. */ val counts: List<Int>, val late: Int,
                        /** Fichiers en cours de mise en place dans le dossier Videos, ou qui devront en partir. */ val pending: List<Out> = emptyList(), /** Morceaux restés fermés, faute de la bonne clé. */ val sealed: Int = 0) {
        /**
         * [uses] : empreintes des morceaux qu'elle contient, null pour une version d'avant. [older] : faite de morceaux qui ne sont plus dans le dossier.
         * [announced] : pour une copie légère, ce que la liste de la haute qualité annonçait quand elle a été faite.
         */
        class Out(val name: String, val size: Long, val sha: String? = null, val uses: Set<String>? = null, val ms: Long = 0, val light: Boolean = false, val older: Boolean = false, val announced: Announced? = null) {
            /** Rangée à côté de la vidéo : la supprimer n'est pas supprimer la vidéo. */
            val beside get() = SIDES.any { it in name }
        }
        fun write(f: File, n: Notes) {
            val j = JSONObject().put("signature", signature).put("etat", state.name).put("detail", detail).put("dureeMs", durationMs)
                .put("videos", list(outputs)).also { if (pending.isNotEmpty()) it.put("enCours", list(pending)) }
                .put("morceaux", JSONArray(counts)).put("suite", late).put("morceauxContredits", n.disputed)
                .put("morceauxVerifies", n.checked).put("morceauxEcartes", n.bad).put("morceauxAutreCle", n.sealed).put("morceauxSansEmpreinte", n.unsigned).put("passagesLegers", n.fromLight).put("trous", n.gaps)
                .put("assembleLe", java.time.OffsetDateTime.now().toString())
            save(f, j)
        }
        /** Seules les vidéos changent ; le bilan déjà écrit reste. */
        fun rewrite(f: File) = save(f, JSONObject(f.readText()).put("videos", list(outputs)).also { it.remove("enCours"); if (pending.isNotEmpty()) it.put("enCours", list(pending)) })
        companion object {
            private fun save(f: File, j: JSONObject) { val tmp = File(f.path + ".tmp"); tmp.writeText(j.toString(2)); Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            private fun list(l: List<Out>) = JSONArray(l.map { JSONObject().put("fichier", it.name).put("octets", it.size).putOpt("sha256", it.sha).putOpt("contenu", it.uses?.let(::JSONArray)).put("dureeMs", it.ms).put("legere", it.light).put("avant", it.older)
                .putOpt("annonce", it.announced?.let { a -> JSONObject().put("morceaux", a.count).put("chaine", a.chain).put("dureeMs", a.ms) }) })
            private fun list(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }.map { Out(it.getString("fichier"), it.getLong("octets"), it.optString("sha256").ifEmpty { null },
                it.optJSONArray("contenu")?.let { c -> (0 until c.length()).map { i -> c.getString(i) }.toSet() }, it.optLong("dureeMs"), it.optBoolean("legere"), it.optBoolean("avant"),
                it.optJSONObject("annonce")?.let { a -> Announced(a.getInt("morceaux"), a.getString("chaine"), a.getLong("dureeMs")) }) }
            fun read(f: File): Saved? = runCatching {
                val j = JSONObject(f.readText())
                Saved(j.getString("signature"), State.valueOf(j.getString("etat")), j.getString("detail"), j.getLong("dureeMs"),
                    list(j.getJSONArray("videos")), j.optJSONArray("morceaux")?.let { c -> (0 until c.length()).map { c.getInt(it) } }.orEmpty(), j.optInt("suite"),
                    j.optJSONArray("enCours")?.let { list(it) }.orEmpty(), j.optInt("morceauxAutreCle"))
            }.getOrNull()
        }
    }

    companion object {
        /**
         * La petite image ne devient la vidéo principale que si elle montre nettement plus de la prise : cinq secondes, ou un tiers de plus.
         * Téléphone coupé en pleine prise, elle a souvent deux secondes d'avance : la haute qualité reste devant, et la suite est à côté.
         */
        internal fun lightIsMain(lightUs: Long, highUs: Long): Boolean { val more = lightUs - highUs; return more > 5_000_000 || more > 1_000_000 && more * 3 > highUs }

        /** Sans accent : certains systèmes sans réglage de langue (petits serveurs) refusent les noms accentués. */
        const val VIDEOS = "Videos"
        private const val STATE = ".temoin"
        /** Vidéos produites pour la prise [name], et leur empreinte notée à la fin de l'assemblage. */
        internal fun outputs(videos: File, name: String): List<Video> = Saved.read(File(File(videos, STATE), "$name.json"))?.outputs.orEmpty().map { Video(File(videos, it.name), it.sha, it.older) }
        /** [older] : faite de morceaux qui ne sont plus dans le dossier de la prise. */
        internal class Video(val file: File, val sha: String?, val older: Boolean)
        private const val WORK = ".en-cours-"
        /** Fins de nom des vidéos rangées à côté de la principale. */
        const val HD_ASIDE = " - haute qualite, incomplete.mp4"
        const val LIGHT_ASIDE = " - version legere.mp4"
        const val CONTESTED = " - version contestee.mp4"
        /** Arrivé sous le nom d'une prise dont la vidéo était déjà faite, sans la contenir. */
        const val LATER = " - arrivee ensuite.mp4"
        private const val WHOLE_TEXT = " Une vidéo entière est arrivée ensuite du téléphone, sous ce nom : elle est dans le dossier d'origine, « ${Receiver.ROOT} », à regarder avec prudence."
        /** Le temps de déplacer le dossier de réception, puis de l'indiquer au logiciel. */
        private const val MOVING_MS = 600_000L
        private const val LATER_TEXT = " Attention : d'autres morceaux sont arrivés ensuite sous le nom de cette prise, sans contenir cette vidéo ; elle est gardée telle quelle."
        private val SIDES = listOf(HD_ASIDE, LIGHT_ASIDE, CONTESTED, LATER, " - suite non verifiee.mp4").map { it.removeSuffix(".mp4") }
        /** Les deux versions d'une prise ne s'arrêtent pas à l'image près. */
        private const val SEAM_MS = 1_500L
        private const val FRAME_US = 33_333L
        private const val MAX_PIECE_MS = 120_000L
        /** Avance permise du son sur l'image, au début d'un morceau. */
        private const val MAX_EARLY_MS = 2_000L
        /** Images et sons par seconde : moins de 300 dans une vraie vidéo, même au ralenti. */
        private const val MAX_PER_S = 1_000L
        /** Morceaux piégés écartés un par un : chaque recherche refait plusieurs fois la vidéo. */
        private const val MAX_TRAPS = 3
        /**
         * Morceaux lisibles un par un, mais impossibles à coller ensemble : écarte celui avec lequel tout échoue, puis recommence. Des pièges en nombre
         * ne peuvent être que des ajouts, numérotés après les vrais (rien n'est remplaçable) : on s'arrête alors juste avant le premier.
         */
        internal fun <T> joinable(all: List<T>, works: (List<T>) -> Boolean): List<T> {
            var l = all
            for (turn in 0..MAX_TRAPS) {
                if (l.isEmpty() || works(l)) return l
                var ok = 0; var ko = l.size // les [ok] premiers se collent, les [ko] premiers non
                while (ko - ok > 1) { val m = (ok + ko) / 2; if (works(l.take(m))) ok = m else ko = m }
                l = if (turn < MAX_TRAPS) l.take(ko - 1) + l.drop(ko) else l.take(ok)
            }
            return l
        }
        /** Noms exacts écrits par l'app : « seg_4.mp4 » ne peut pas passer pour « seg_000004.mp4 ». */
        internal val PIECE = Regex("seg_(\\d{6})\\.mp4(\\.age)?(${Regex.escape(Receiver.OTHER)}.*)?")
        /** Position ou durée la plus grande possible : une semaine. */
        private const val MAX_US = 604_800_000_000L

        /** Texte du bouton qui ouvre la [i]e vidéo d'un enregistrement. */
        fun title(videos: List<File>, i: Int): String {
            fun kind(f: File) = when {
                "suite non verifiee" in f.name -> "Suite non vérifiée"
                "version contestee" in f.name -> "Version contestée"
                "arrivee ensuite" in f.name -> "Arrivée ensuite (à vérifier)"
                "camera avant" in f.name -> "Caméra avant"
                "haute qualite" in f.name -> "Haute qualité (incomplète)"
                "version legere" in f.name -> "Version légère"
                else -> "Regarder"
            }
            val k = kind(videos[i]); val same = videos.indices.filter { kind(videos[it]) == k }
            return if (same.size == 1) k else if (k == "Regarder") "Regarder la partie ${same.indexOf(i) + 1}" else "$k, partie ${same.indexOf(i) + 1}"
        }

        fun span(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d h %02d min".format(s / 3600, s / 60 % 60) else if (s >= 60) "%d min %02d s".format(s / 60, s % 60) else "$s s" }
    }
}
