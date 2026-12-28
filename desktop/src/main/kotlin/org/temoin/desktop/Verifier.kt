package org.temoin.desktop

import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.tsp.TimeStampResponse
import org.json.JSONObject
import org.temoin.Age
import java.io.File
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Vérification d'une prise : recalcule l'empreinte de chaque fichier (après déchiffrement s'il le faut),
 * la chaîne d'empreintes, et contrôle l'horodatage certifié RFC 3161. Peut aussi déchiffrer et
 * produire un rapport HTML lisible par un tiers (avocat, journaliste, enquêteur).
 *
 * Deux exigences : le rapport ne dit jamais plus que ce qu'il a contrôlé (tout morceau présent est soit vérifié, soit cité comme non couvert),
 * et rien de ce qu'un téléphone saisi envoie après coup ne peut faire passer une vraie prise pour suspecte.
 */
class Verifier(private val identities: List<Age.Identity>) {
    constructor(identity: Age.Identity?) : this(listOfNotNull(identity))
    /** Avant de lire un fichier : remplacé dans les essais pour imiter un antivirus. */
    internal var opening: (File) -> Unit = {}
    data class Line(val ok: Boolean?, val what: String, val detail: String)
    enum class Verdict {
        /** Prise terminée, entière, empreintes toutes justes. */ COMPLETE,
        /** Rien de modifié dans ce qui a été contrôlé, mais il manque quelque chose : voir [Report.reasons]. */ PARTIAL,
        /** Aucune vidéo n'a pu être contrôlée. */ UNCHECKED,
        ANOMALY,
    }
    /** [sealed] : des vidéos chiffrées n'ont pas pu être contrôlées, faute de la bonne clé de secours. [stamped] : daté par une autorité reconnue ici ; [dubious] : horodatage d'une autorité inconnue, que n'importe qui peut fabriquer. */
    data class Report(val session: File, val lines: List<Line>, val verdict: Verdict, val reasons: List<String>, /** Doutes sur la date annoncée par le téléphone. */ val dates: List<String>, val sealed: Boolean, val stamped: Boolean, val dubious: Boolean) {
        val ok get() = verdict == Verdict.COMPLETE
        val title get() = when (verdict) {
            Verdict.COMPLETE -> "Prise complète, aucune modification détectée"
            Verdict.PARTIAL -> "Aucune modification détectée dans ce qui a été contrôlé, mais la preuve est incomplète"
            Verdict.UNCHECKED -> "Contrôle incomplet, aucune vidéo n'a pu être vérifiée"
            Verdict.ANOMALY -> "Anomalies détectées"
        }
    }

    /** Aucune des clés de secours saisies n'ouvre ce fichier : il n'a pas pu être contrôlé, ce qui n'est pas une anomalie. */
    private class NoKey : Exception()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Empreinte SHA-256 de la vidéo en clair ; si [decryptTo] est fourni, y écrit aussi la vidéo déchiffrée. */
    private fun plainSha(f: File, decryptTo: File?, sealed: Boolean = f.name.endsWith(".age")): ByteArray {
        val md = MessageDigest.getInstance("SHA-256"); opening(f)
        if (sealed) {
            // Plusieurs téléphones, donc plusieurs clés de secours : chacune est essayée.
            val opened = identities.any { id ->
                md.reset()
                val sink: OutputStream = decryptTo?.also { it.parentFile.mkdirs() }?.outputStream()?.buffered() ?: OutputStream.nullOutputStream()
                try { sink.use { s -> DigestOutputStream(s, md).use { d -> f.inputStream().buffered().use { Age.decrypt(it, d, id) } } }; true } catch (e: Age.WrongKeyException) { false }
            }
            if (!opened) { decryptTo?.delete(); throw NoKey() }
        } else {
            decryptTo?.let { f.copyTo(it, overwrite = true) }
            return raw(f)
        }
        return md.digest()
    }

    /**
     * Fichier désigné par le manifeste, jamais en dehors du dossier de la prise (manifeste falsifié). Présent à la fois chiffré et en clair,
     * c'est le premier arrivé qui est contrôlé, celui de la vidéo assemblée ; sans journal, le chiffré, qu'on ne peut pas ajouter après coup sans le dire.
     */
    private fun find(base: File, dir: File, rel: String, journal: Journal): File? = listOf(File(dir, "$rel.age"), File(dir, rel))
        .map { it.canonicalFile }.filter { it.isFile && it.path.startsWith(base.path + File.separator) }
        .also { if (it.size > 1) twice++ }.minByOrNull { journal.rank(it.relativeTo(base).invariantSeparatorsPath) }
    private var twice = 0

    private fun outFor(base: File, decryptDir: File?, f: File): File? {
        decryptDir ?: return null
        val root = decryptDir.canonicalFile
        val out = File(root, f.relativeTo(base).path.removeSuffix(".age")).canonicalFile
        return out.takeIf { it.path.startsWith(root.path + File.separator) && it != f }
    }

    /** Ce qui a été constaté pour une suite de morceaux (haute qualité, version légère ou caméra avant). */
    private class Track(val label: String) {
        var total = 0; var good = 0; var missing = 0; var bad = 0; var sealed = 0; var uncovered = 0; /** Ouverts dans un autre logiciel. */ var held = 0
        var doubt: String? = null; var clear = 0; var wholes = 0; var wholesGood = 0; var finished = false; var endUs = 0L; var stamp: Date? = null; var recognised = false
        val entire get() = finished && bad == 0 && uncovered == 0 && total + wholes > 0 && (total > 0 && good == total || wholeCounts && wholes > 0 && wholesGood == wholes)
        val checked get() = good > 0 || wholeCounts && wholesGood > 0
        /** La vidéo est ce fichier complet (dossier copié d'un NAS). Reçu ici avec des morceaux, il n'en est qu'un ajout : la vidéo est faite des morceaux. */
        var wholeCounts = true
        val why = LinkedHashSet<String>()
    }

    fun verify(session: File, decryptDir: File? = null, onProgress: (String) -> Unit = {}): Report {
        val lines = ArrayList<Line>(); val reasons = LinkedHashSet<String>(); val doubts = ArrayList<String>(); twice = 0
        val lightDir = Manifests.lightDir(session); val head = Manifests.read(File(session, Journal.MAIN)); var main: Track? = null
        fun one(path: String, folder: String, label: String, track: String, vararg traces: String): Track? {
            // Manifeste d'abord, journal ensuite : sur une prise qui arrive encore, le journal connaît alors tout ce que le manifeste annonce.
            val raw = File(session, path).takeIf { it.isFile && it.length() <= Manifests.MAX_BYTES }?.readBytes(); val journal = Journal(session)
            // Ajoutée après coup, une « caméra avant » ou une version légère peut contenir n'importe quoi : elle ne prouve rien, et ne retire rien à la vraie prise.
            val foreign = traces.isNotEmpty() && Manifests.foreign(head, journal, track, *traces)
            val own = ArrayList<Line>()
            val t = runCatching { track(session, path, raw, folder, label, journal, decryptDir, own, main?.let { it.wholes > 0 && track == "light" } == true, onProgress) }
                .getOrElse { own += Line(if (held(it)) null else false, path, "contrôle impossible : ${said(it)}"); Track(label).apply { if (held(it)) why += "$label : un fichier est ouvert dans un autre logiciel" else bad++ } } ?: return null
            if (foreign) { lines += Line(null, path, "$label : arrivé après la fin de la prise, sans que rien ne l'ait annoncé avant : impossible de dire si elle en fait partie, elle n'est donc pas comptée"); return null }
            lines += own; return t
        }
        main = one(Journal.MAIN, "morceaux", "haute qualité", "full")
        val light = one("$lightDir/manifest.json", lightDir, "version légère", "light", "$lightDir/")
        val front = one("manifest-avant.json", "morceaux-avant", "caméra avant", "avant", "morceaux-avant/", "manifest-avant.", "${session.name}-avant")
        val tracks = listOfNotNull(main, light, front)
        if (tracks.isEmpty() && lines.isEmpty()) lines += Line(false, "Manifeste", "aucun manifest.json dans ce dossier : choisissez le dossier d'une prise")

        // La haute qualité est entière : une réserve sur la version légère, qui n'est qu'une copie réduite, ne lui retire rien.
        for (t in tracks) if (t === light && main?.entire == true) t.why.forEach { lines += Line(null, "Version légère", "$it ; sans conséquence, la haute qualité est entière") } else reasons += t.why
        val hd = main?.takeIf { it.checked }
        if (main != null && light != null && light.checked) {
            if (!main.entire && light.entire) reasons += "la version légère est entière et inchangée ; c'est la haute qualité qui ne l'est pas"
            // La fin a pu être annoncée trop tôt par quelqu'un d'autre : la version légère, arrivée avant, le montre.
            if (hd != null && light.endUs > hd.endUs + 1_500_000) reasons += "la version légère montre ${(light.endUs - hd.endUs) / 1_000_000} s de plus que la haute qualité"
        }
        tracks.mapNotNullTo(doubts) { it.doubt }; dates(session, Journal(session), tracks, lines, doubts)
        val others = session.walkTopDown().maxDepth(2).count { it.isFile && Receiver.OTHER in it.name }
        if (others > 0) lines += Line(null, Receiver.JOURNAL, "$others fichier(s) reçu(s) ensuite avec un contenu différent, gardé(s) à part (« autre-version ») ; seuls les premiers arrivés sont contrôlés ici")
        if (twice > 0) lines += Line(null, Receiver.JOURNAL, "$twice fichier(s) présent(s) à la fois chiffré(s) et en clair : seul le premier arrivé est contrôlé ici")
        assembled(session).let { l -> lines += l; if (l.any { OLDER in it.detail }) reasons += "une vidéo déjà faite a été gardée telle quelle : ce rapport ne la contrôle pas" }
        val verdict = when {
            lines.any { it.ok == false } -> Verdict.ANOMALY
            tracks.none { it.checked } -> Verdict.UNCHECKED
            reasons.isEmpty() && main?.entire == true && front?.entire != false -> Verdict.COMPLETE
            else -> Verdict.PARTIAL
        }
        return Report(session, lines, verdict, reasons.toList(), doubts, tracks.any { it.sealed > 0 }, tracks.any { it.recognised }, tracks.any { it.stamp != null && !it.recognised })
    }

    /** Contrôle le manifeste [path] et TOUS les morceaux du dossier [folder], y compris ceux que le manifeste n'annonce pas. Null s'il n'y a rien. */
    private fun track(session: File, path: String, raw: ByteArray?, folder: String, label: String, journal: Journal, decryptDir: File?, lines: MutableList<Line>, /** Fin déjà dite par le manifeste principal (version 0.8.0). */ over: Boolean, onProgress: (String) -> Unit): Track? {
        val base = session.canonicalFile; val m = File(session, path); val dir = m.parentFile; val t = Track(label); val reasons = t.why
        val present = File(session, folder).listFiles().orEmpty().mapNotNull { f -> Assembler.PIECE.matchEntire(f.name)?.let { f.takeIf { f.isFile } } }.map { "seg_" + it.name.substringAfter("seg_").substringBefore('.') + ".mp4" }.toSortedSet()
        if (!m.isFile && present.isEmpty()) return null
        val j = raw?.let(Manifests::parse)
        if (m.isFile && j == null) { lines += Line(false, path, "illisible"); t.bad++ }
        val noted = journal.noted(path); val unnoted = j != null && noted.isNotEmpty() && hex(MessageDigest.getInstance("SHA-256").digest(raw)) !in noted

        // Un seul dossier permis, celui dont les morceaux forment la vidéo. À plat : prises des toutes premières versions de l'app.
        val prefix = Manifests.prefix(dir.name, m.name)!!.let { if (it.isNotEmpty() && !File(session, folder).isDirectory) "" else it }
        val secret = j?.optString("encrypted")?.startsWith("age") == true
        val listed = HashSet<String>(); val segs = j?.optJSONArray("segments"); var chain = ByteArray(32); var strange = 0; var lost = 0; t.total = segs?.length() ?: 0
        for (i in 0 until t.total) {
            val s = segs!!.getJSONObject(i); val rel = s.getString("file"); val expected = s.getString("sha256")
            if (!Manifests.isPiece(rel, prefix) || !listed.add(rel.removePrefix(prefix))) { t.bad++; lines += Line(false, rel, "entrée inattendue dans ce manifeste : fichier ou dossier que l'app n'utilise pas"); continue }
            onProgress("Vérification de $rel")
            t.endUs = maxOf(t.endUs, s.optLong("startUs", t.endUs) + s.optLong("durationMs") * 1000)
            // La chaîne se recalcule à partir des empreintes du manifeste, que le fichier soit présent ou non.
            chain = MessageDigest.getInstance("SHA-256").run { update(chain); update(unhex(expected)); digest() }
            if (hex(chain) != s.getString("chain")) { lines += Line(false, path, "chaîne d'empreintes rompue au segment ${i + 1} : manifeste modifié"); t.bad++; break }
            val f = find(base, dir, rel, journal) ?: run { t.missing++; null } ?: continue
            if (secret && !f.name.endsWith(".age")) t.clear++
            val got = runCatching { hex(plainSha(f, outFor(base, decryptDir, f))) }.getOrElse { if (it is NoKey) { t.sealed++; continue }; if (held(it)) t.held++ else t.bad++; lines += Line(if (held(it)) null else false, rel, said(it)); continue }
            if (got == expected) { t.good++; if (unnoted) journal.sha(f.relativeTo(base).invariantSeparatorsPath).let { if (it == null) lost++ else if (it != hex(raw(f))) strange++ }; continue }
            t.bad++; lines += Line(false, rel, "empreinte différente : fichier modifié ou corrompu" + if (rival(f, expected)) " ; une autre version, arrivée ensuite et gardée à part, correspond, elle, au manifeste" else "")
        }
        if (unnoted) {
            // Il prolonge ce qui a été noté, et rien de ce qu'il annonce ne contredit le journal : des lignes ont été perdues, ce n'est pas une retouche.
            if (t.bad == 0 && strange == 0 && journal.beyond(path, t.total, j!!.has("finishedAtMs"))) {
                lines += Line(null, path, "la dernière version de ce manifeste n'est pas dans le journal de cet ordinateur (coupure de courant à ce moment-là ?)"); reasons += "$label : l'arrivée de la dernière version du manifeste" + (if (lost > 0) " et de $lost morceau(x)" else "") + " n'a pas été notée"
            } else { lines += Line(false, path, "ce manifeste a été modifié sur cet ordinateur depuis son arrivée"); t.bad++ }
        }
        t.wholeCounts = journal.empty || present.isEmpty()
        val complete = j?.optJSONArray("complete"); t.wholes = complete?.length() ?: 0; var absent = 0
        for (i in 0 until t.wholes) {
            val c = complete!!.getJSONObject(i); val rel = c.getString("file")
            if ('/' in rel || '\\' in rel || !rel.endsWith(".mp4")) { t.bad++; lines += Line(false, rel, "entrée inattendue dans ce manifeste : fichier ou dossier que l'app n'utilise pas"); continue }
            val f = find(base, dir, rel, journal) ?: run { absent++; null } ?: continue
            onProgress("Vérification de ${f.name}")
            val got = runCatching { hex(plainSha(f, outFor(base, decryptDir, f))) }.getOrElse { if (it is NoKey) { t.sealed++; lines += Line(null, f.name, "chiffré : non contrôlé, faute de la bonne clé de secours"); continue }; if (held(it)) t.held++ else t.bad++; lines += Line(if (held(it)) null else false, f.name, said(it)); continue }
            val same = got == c.getString("sha256"); if (same) t.wholesGood++ else t.bad++
            lines += Line(same, rel, if (same) "vidéo complète intacte (${c.optLong("durationMs") / 1000} s)" + (if (t.wholeCounts) "" else ", mais ce n'est pas elle qui a servi : la vidéo de cet ordinateur est faite des morceaux") else "empreinte différente : fichier modifié ou corrompu")
        }
        t.finished = j?.has("finishedAtMs") == true || t.wholes > 0
        if (j != null) lines += Line(if (t.bad > 0) false else if (t.checked) true else null, "$path ($label)",
            "${t.good} morceau(x) vérifié(s) sur ${t.total}" + (if (t.missing > 0) ", ${t.missing} absent(s) de ce dossier" else "") + (if (t.sealed > 0) ", ${t.sealed} non contrôlé(s) faute de la bonne clé de secours" else "") + (if (t.held > 0) ", ${t.held} ouvert(s) dans un autre logiciel" else "") + (if (t.bad > 0) ", ${t.bad} en échec" else "") + (if (absent > 0) " ; fichier complet absent de ce dossier" else ""))
        else if (!m.isFile) { lines += Line(null, path, "aucun manifeste arrivé pour cette suite de morceaux"); reasons += "$label : aucun manifeste n'est arrivé, le téléphone n'atteste donc rien" }

        // Tout morceau présent est dans la vidéo : le dire s'il n'est annoncé par aucun manifeste.
        val (late, open) = (present - listed).partition { n -> t.finished && !journal.arrivedBeforeEnd("$folder/$n", path) && !journal.arrivedBeforeEnd("$folder/$n.age", path) }
        if (late.isNotEmpty()) lines += Line(null, "$folder/", "${late.size} morceau(x) inconnu(s) du manifeste final (${names(late)}) : ne pas considérer comme une preuve ; la vidéo principale ne les contient pas")
        if (open.isNotEmpty()) {
            t.uncovered = open.size; var same = 0; var changed = 0; val at = ArrayList<java.time.OffsetDateTime>()
            for (n in open) {
                val f = find(base, File(session, folder), n, journal) ?: continue; val p = f.relativeTo(base).invariantSeparatorsPath
                journal.time(p)?.let { at += it }
                journal.sha(p)?.let { if (it == hex(raw(f))) same++ else { changed++; t.bad++; lines += Line(false, p, "modifié sur cet ordinateur depuis son arrivée") } }
                outFor(base, decryptDir, f)?.let { o -> runCatching { plainSha(f, o) }.onFailure { o.delete() } } // les dernières secondes comptent souvent le plus
            }
            lines += Line(null, "$folder/", "${open.size} morceau(x) présent(s) dans la vidéo mais annoncé(s) par aucun manifeste (${names(open)})" +
                (if (at.isNotEmpty()) ", arrivé(s) ici entre ${fmt(at.min())} et ${fmt(at.max())}" else "") + (if (same > 0 && changed == 0) " ; inchangé(s) depuis, selon le journal de cet ordinateur" else ""))
            reasons += "$label : ${open.size} morceau(x) non couvert(s) par le téléphone" + if (same == open.size) ", dont seul le journal de cet ordinateur atteste l'arrivée" else ""
        }
        if (t.missing > 0 && t.wholesGood < maxOf(1, t.wholes)) reasons += "$label : ${t.missing} morceau(x) annoncé(s) sur ${t.total} manque(nt)"
        if (t.clear > 0) reasons += "$label : ${t.clear} morceau(x) en clair, alors que le téléphone annonce une prise chiffrée"
        if (t.sealed > 0) reasons += "$label : ${t.sealed} fichier(s) chiffré(s) non contrôlé(s), il faut la bonne clé de secours"
        if (t.held > 0) reasons += "$label : ${t.held} fichier(s) ouvert(s) dans un autre logiciel, non contrôlé(s) : refaites le rapport"
        if (j != null && !t.finished && !over) reasons += "$label : la fin de la prise n'a pas été annoncée par le téléphone (coupure, ou envoi interrompu)"
        if (j?.optBoolean("interrupted") == true) lines += Line(null, "$path ($label)", "le téléphone s'est arrêté en pleine prise ; ce manifeste a été terminé au lancement suivant de l'app")
        if (j != null) {
            val said = j.optString("session")
            if (said.isNotEmpty() && said != session.name) { lines += Line(null, path, "ce manifeste est celui de la prise « $said », mais le dossier s'appelle « ${session.name} »"); reasons += "le nom du dossier n'est pas celui de la prise" }
            val (line, date) = stamp(m, noted.isNotEmpty() && !unnoted && t.bad == 0); lines += line; t.stamp = date; t.recognised = date != null && line.ok == true
            val end = j.optLong("finishedAtMs").takeIf { it > 0 }
            // Un horodatage d'une autorité inconnue ne prouve rien : ni pour, ni contre. N'importe qui peut en envoyer un après coup.
            if (t.recognised && date != null && end != null && Math.abs(date.time - end) > DAY) t.doubt = "$label : fin annoncée le ${fmt(Date(end))}, mais horodatée le ${fmt(date)} seulement ; la date de la prise n'est donc pas prouvée"
        }
        return t
    }

    /** Vrai si une autre version de [f], arrivée ensuite sous le même nom et gardée à part, a l'empreinte annoncée. */
    private fun rival(f: File, expected: String) = f.parentFile.listFiles { o -> o.isFile && o.name.startsWith(f.name + Receiver.OTHER) }.orEmpty().take(20)
        .any { o -> runCatching { hex(plainSha(o, null, sealed = f.name.endsWith(".age"))) }.getOrNull() == expected }

    /** Dates : celle du nom, celles notées par cet ordinateur. */
    private fun dates(session: File, journal: Journal, tracks: List<Track>, lines: MutableList<Line>, doubts: MutableList<String>) {
        val (first, last) = journal.span() ?: return
        lines += Line(null, "Réception", "arrivée sur cet ordinateur entre ${fmt(first)} et ${fmt(last)}, d'après l'horloge de cet ordinateur")
        val named = runCatching { java.time.LocalDateTime.parse(session.name.take(19), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull() ?: return
        if (tracks.isNotEmpty() && Math.abs(first.toInstant().toEpochMilli() - named) > DAY) doubts += "la prise se dit du ${fmt(Date(named))}, mais rien n'est arrivé ici avant le ${fmt(first)} : seule cette dernière date est attestée"
    }

    /** Vidéos produites ici : leur empreinte relie le fichier que l'on montre à ce rapport. */
    private fun assembled(session: File): List<Line> = runCatching {
        val root = session.canonicalFile.parentFile?.takeIf { it.name == Receiver.ROOT }?.parentFile ?: return emptyList()
        Assembler.outputs(File(root, Assembler.VIDEOS), session.name).filter { it.file.isFile }.map { v ->
            val now = runCatching { hex(raw(v.file)) }.getOrElse { said(it) }
            Line(null, "${Assembler.VIDEOS}/${v.file.name}", (if (v.older) OLDER else "vidéo assemblée ici à partir de ces morceaux") + ", SHA-256 $now" + if (v.sha != null && v.sha != now && now.length == 64) " ; MODIFIÉE depuis son assemblage" else "")
        }
    }.getOrDefault(emptyList())

    private val OLDER = "vidéo faite avant et gardée telle quelle : les morceaux de ce dossier n'en disent rien"
    /** Tenu par un antivirus ou un lecteur : rien ne dit qu'il soit abîmé. */
    private fun held(e: Throwable) = e is java.nio.file.FileSystemException || e is java.io.FileNotFoundException
    /** Ce rapport est fait pour être donné : l'erreur du système citerait le dossier personnel, donc le nom du compte. */
    private fun said(e: Throwable) = if (held(e)) "ouvert dans un autre logiciel, non contrôlé : refaites le rapport" else if (e is java.io.IOException) "illisible (${e.javaClass.simpleName})" else e.message ?: e.javaClass.simpleName
    private fun names(l: List<String>) = if (l.size <= 4) l.joinToString() else "${l.first()} … ${l.last()}"
    private fun raw(f: File): ByteArray {
        opening(f)
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest()
    }

    /** Horodatage RFC 3161 : l'empreinte datée doit être celle du manifeste, et la signature de l'autorité valide. */
    fun checkTimestamp(manifest: File): Line = stamp(manifest, false).first

    /** [known] : le manifeste est, de façon sûre, celui qui est arrivé ; un horodatage sans rapport est alors un ajout sans valeur, et non le signe d'un manifeste modifié. */
    private fun stamp(manifest: File, known: Boolean): Pair<Line, Date?> {
        val name = manifest.nameWithoutExtension + ".tsr"
        // Un téléphone volé peut envoyer un faux horodatage avant le vrai : le vrai est alors rangé à côté (voir Receiver.publish).
        val all = manifest.parentFile.listFiles { f -> f.isFile && (f.name == name || f.name.startsWith(name + Receiver.OTHER)) }.orEmpty().sortedBy { it.name }.take(50)
        if (all.isEmpty()) return Line(null, name, "pas d'horodatage certifié (pas de réseau en fin de prise ?)") to null
        val found = all.map { checkTimestamp(manifest, it) }
        val best = found.firstOrNull { it.first.ok == true } ?: found.firstOrNull { it.second != null } ?: found.firstOrNull { it.first.ok == null } ?: found.first()
        return if (best.first.ok == false && known) Line(null, name, "fichier reçu sans rapport avec cette prise, ignoré : pas d'horodatage certifié") to null else best
    }

    /** Date certifiée seulement si la signature de l'autorité est valable. */
    private fun checkTimestamp(manifest: File, tsr: File): Pair<Line, Date?> {
        return runCatching {
            if (tsr.length() > 1 shl 20) error("fichier trop gros")
            val token = TimeStampResponse(tsr.readBytes()).timeStampToken ?: error("réponse sans jeton")
            val digest = MessageDigest.getInstance("SHA-256").digest(manifest.readBytes())
            if (!token.timeStampInfo.messageImprintDigest.contentEquals(digest)) return Line(false, tsr.name, "l'horodatage ne correspond pas à ce manifeste") to null
            val certs = token.certificates.getMatches(null).filterIsInstance<X509CertificateHolder>()
            val cert = certs.firstOrNull { token.sid.match(it) } ?: return Line(null, tsr.name, "daté du ${fmt(token.timeStampInfo.genTime)} ; certificat de l'autorité non inclus, signature à vérifier avec openssl") to null
            token.validate(JcaSimpleSignerInfoVerifierBuilder().build(cert))
            val date = fmt(token.timeStampInfo.genTime)
            if (trustedChain(cert, certs, token.timeStampInfo.genTime)) Line(true, tsr.name, "daté du $date par « ${cert.subject} », autorité reconnue") to token.timeStampInfo.genTime
            else Line(null, tsr.name, "daté du $date par « ${cert.subject} », autorité inconnue de cet ordinateur : date non prouvée, car n'importe qui peut fabriquer un tel horodatage. " +
                "Ajoutez son certificat racine (fichier .pem, par ex. cacert.pem de freetsa.org) dans le dossier « .temoin/autorites » de votre compte pour la reconnaître.") to token.timeStampInfo.genTime
        }.getOrElse { Line(false, tsr.name, "horodatage invalide : ${it.message}") to null }
    }

    /** Dossier des certificats racines d'autorités d'horodatage ajoutés par l'utilisateur. */
    private fun tsaDir() = File(System.getProperty("user.home"), ".temoin/autorites")

    /** Chaîne de certificats de l'autorité jusqu'à une racine de confiance (Java, ou ajoutée par l'utilisateur). */
    private fun trustedChain(signer: X509CertificateHolder, all: List<X509CertificateHolder>, at: Date): Boolean = runCatching {
        val conv = org.bouncycastle.cert.jcajce.JcaX509CertificateConverter()
        val anchors = HashSet<java.security.cert.TrustAnchor>()
        val tmf = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as java.security.KeyStore?) }
        tmf.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().flatMap { it.acceptedIssuers.toList() }.forEach { anchors += java.security.cert.TrustAnchor(it, null) }
        val cf = java.security.cert.CertificateFactory.getInstance("X.509")
        tsaDir().listFiles { f -> f.name.endsWith(".pem") || f.name.endsWith(".crt") }.orEmpty().forEach { f ->
            f.inputStream().use { cf.generateCertificates(it) }.filterIsInstance<java.security.cert.X509Certificate>().forEach { anchors += java.security.cert.TrustAnchor(it, null) }
        }
        if (anchors.isEmpty()) return false
        val target = conv.getCertificate(signer)
        val params = java.security.cert.PKIXBuilderParameters(anchors, java.security.cert.X509CertSelector().apply { certificate = target }).apply {
            isRevocationEnabled = false; date = at // valable au moment de la signature, même si le certificat a expiré depuis
            addCertStore(java.security.cert.CertStore.getInstance("Collection", java.security.cert.CollectionCertStoreParameters(all.map { conv.getCertificate(it) })))
        }
        java.security.cert.CertPathBuilder.getInstance("PKIX").build(params)
        true
    }.getOrDefault(false)

    private fun fmt(d: Date) = SimpleDateFormat("dd/MM/yyyy à HH:mm:ss (z)", Locale.FRANCE).format(d)
    private fun fmt(d: java.time.OffsetDateTime) = fmt(Date.from(d.toInstant()))
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    companion object {
        /** Une prise peut durer plusieurs heures, et deux horloges être mal réglées : en dessous d'un jour, un écart ne dit rien. */
        private const val DAY = 24 * 3_600_000L

        /** Écrit le rapport sans jamais suivre un lien : dans un dossier reçu d'un inconnu, « rapport-verification.html » pourrait désigner un autre fichier de cet ordinateur. */
        fun write(r: Report, to: File): File {
            val tmp = java.nio.file.Files.createTempFile(to.absoluteFile.parentFile.toPath(), ".rapport", ".tmp")
            try { java.nio.file.Files.write(tmp, html(r).toByteArray()); java.nio.file.Files.move(tmp, to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) } finally { java.nio.file.Files.deleteIfExists(tmp) }
            return to
        }

        fun html(r: Report): String {
            fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val rows = r.lines.joinToString("") { l ->
                val mark = when (l.ok) { true -> "✔"; false -> "✘"; null -> "–" }
                "<tr><td>$mark</td><td>${esc(l.what)}</td><td>${esc(l.detail)}</td></tr>"
            }
            return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><title>Rapport de vérification Témoin</title>
<style>body{font:16px system-ui,sans-serif;max-width:900px;margin:2em auto;padding:0 1em}td{padding:6px;border-bottom:1px solid #ddd;vertical-align:top}</style></head><body>
<h1>Rapport de vérification</h1><p>Prise : <b>${esc(r.session.name)}</b><br>Vérifié le ${SimpleDateFormat("dd/MM/yyyy à HH:mm", Locale.FRANCE).format(Date())} avec le logiciel libre Témoin.</p>
<h2>Résultat : ${esc(r.title.replaceFirstChar { it.lowercase() })}</h2>
${if ((r.reasons + r.dates).isEmpty()) "" else "<p>À savoir :</p><ul>" + (r.reasons + r.dates).joinToString("") { "<li>${esc(it)}</li>" } + "</ul>"}
<table>$rows</table>
<p>Méthode : chaque morceau et le fichier complet portent une empreinte SHA-256, enchaînées dans manifest.json (chain_n = SHA-256(chain_{n-1} || empreinte_n)) ;
${if (r.stamped) "le manifeste est daté par une autorité d'horodatage RFC 3161." else if (r.dubious) "le manifeste porte un horodatage RFC 3161, mais d'une autorité que cet ordinateur ne connaît pas : cette date n'est PAS prouvée ici." else "ce manifeste n'est PAS daté par une autorité d'horodatage : les dates ci-dessus sont celles du téléphone et de cet ordinateur."}
Ce contrôle dit si les fichiers ont changé depuis que le téléphone les a annoncés ; il ne dit ni qui tenait le téléphone, ni ce qui s'est passé devant l'objectif.
Vérification indépendante possible avec <code>sha256sum</code>${if (r.stamped || r.dubious) " et <code>openssl ts -verify</code>" else ""}.</p></body></html>"""
        }
    }
}
