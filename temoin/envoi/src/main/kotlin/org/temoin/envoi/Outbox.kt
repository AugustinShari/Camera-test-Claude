package org.temoin.envoi

import org.temoin.contrat.Journal
import org.temoin.contrat.Listed
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import java.io.File

/** Un envoi à faire. */
class Parcel internal constructor(
    val take: String, val name: String, val path: String, val content: Content, internal val receipt: String,
)

/** Une prise vue par l'envoi : ses morceaux, sa liste, et ce que l'ordinateur en a confirmé. */
internal class Shipment(
    private val dir: File, val list: Manifest, private val receipts: Receipts, private val aside: SetAside,
    private val now: () -> Long,
) {
    private val again = File(dir, AGAIN)
    private var listAt = 0L
    private var listBytes = 0L

    /** Morceaux confirmés sans aucun trou depuis le début. */
    private var sure = 0

    val whole get() = receipts.has(Receipts.WHOLE)

    /** Fin du dernier morceau à l'abri, tous les précédents l'étant aussi. */
    fun safeUntilUs(): Long {
        val pieces = list.pieces()
        while (sure < pieces.size && receipts.has(pieces[sure].name)) sure++
        return if (sure == 0) 0 else pieces[sure - 1].endUs
    }

    /** Ce qui peut partir, dans l'ordre : la liste si elle est en retard, puis les morceaux, anciens d'abord. */
    private fun waiting(): Sequence<Parcel> {
        if (again.exists()) return wholeAgain()
        safeUntilUs()
        val pieces = list.pieces()
        val files = pieces.asSequence().drop(sure).filter { !receipts.has(it.name) }.map(::file).filter { it.exists() }
        if (sure == 0 && files.none()) return emptySequence() // vidéo gardée ici, morceaux déjà supprimés
        return sequence {
            listParcel(pieces)?.let { yield(it) }
            for (f in files) yield(parcel(f.name, "${Names.PIECES_DIR}/${f.name}", Content.of(f), f.name))
        }
    }

    /** « Renvoyer » : les morceaux n'existent plus, la vidéo entière part d'un bloc, après sa liste. */
    private fun wholeAgain(): Sequence<Parcel> = sequence {
        val video = File(dir, Names.video(dir.name))
        if (!video.exists()) return@sequence
        if (!receipts.has(LIST_AGAIN)) {
            yield(parcel(Manifest.NAME, Manifest.NAME, Content.of(list.bytesWithWhole(video)), LIST_AGAIN))
        }
        if (!receipts.has(video.name)) yield(parcel(video.name, video.name, Content.of(video), video.name))
    }

    /** Le dossier de cette prise vient d'être recréé là-bas : les confirmations d'avant ne valent plus rien. */
    fun lost() {
        receipts.forget()
        sure = 0
        listAt = 0
    }

    fun next(): Parcel? = waiting().firstOrNull { aside.ready(it.path) }
        ?: waiting().firstOrNull { aside.onlyStumbled(it.path) }

    private fun file(p: Listed) = File(dir, "${Names.PIECES_DIR}/${p.name}")

    private fun parcel(name: String, path: String, content: Content, receipt: String) =
        Parcel(dir.name, name, "${Computer.ROOT}/${dir.name}/$path", content, receipt)

    private fun listParcel(pieces: List<Listed>): Parcel? {
        val finished = list.finished
        val receipt = "${Manifest.NAME} ${pieces.size}${if (finished) " fin" else ""}"
        if (receipts.has(receipt)) return null
        // Elle grossit : pendant la prise, elle coûterait sinon autant que la vidéo elle-même.
        if (!finished && now() - listAt < maxOf(LIST_EVERY_MS, listBytes / LIST_BYTES_PER_MS)) return null
        return parcel(Manifest.NAME, Manifest.NAME, Content.of(list.bytes()), receipt)
    }

    fun kept(p: Parcel) {
        receipts.add(p.receipt)
        aside.succeeded(p.path)
        if (p.name == Manifest.NAME) {
            listAt = now()
            listBytes = p.content.size
        }
        if (again.exists()) {
            if (!receipts.has(LIST_AGAIN) || !receipts.has(Names.video(dir.name))) return
            receipts.add(Receipts.WHOLE)
            again.delete()
            return
        }
        val pieces = list.pieces()
        if (list.finished && receipts.has("${Manifest.NAME} ${pieces.size} fin") &&
            pieces.all { receipts.has(it.name) }) receipts.add(Receipts.WHOLE)
    }

    companion object {
        /** Présent dans le dossier d'une prise que la personne a demandé de renvoyer. */
        const val AGAIN = "a-renvoyer"
        private const val LIST_AGAIN = "liste entière"
        private const val LIST_EVERY_MS = 4_000L
        private const val LIST_BYTES_PER_MS = 5L
    }
}

/** Tout ce qui attend de partir vers un ordinateur. La prise en cours passe seule ; puis les autres. */
class Outbox(
    private val root: File, private val computer: String, private val journal: Journal,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val aside = SetAside(now)
    private val known = HashMap<String, Shipment>()

    /** Prises où il ne reste rien à envoyer : inutile de les relire. */
    private val settled = HashSet<String>()
    private var followed: Pair<String, Shipment>? = null

    /** La prise qui commence, et sa liste telle qu'elle est en mémoire. */
    @Synchronized
    fun follow(take: File, list: Manifest) {
        val s = shipment(take, list)
        known[take.name] = s
        settled -= take.name
        followed = take.name to s
    }

    private fun shipment(take: File, list: Manifest) =
        Shipment(take, list, Receipts(take, computer, journal), aside, now)

    /** Prise suivie et durée déjà à l'abri depuis son début, en microsecondes. */
    @Synchronized
    fun safe(): Pair<String, Long>? = followed?.let { (name, s) -> name to s.safeUntilUs() }

    @Synchronized
    fun next(): Parcel? {
        followed?.let { (_, s) -> if (!s.list.finished) return s.next() }
        for (take in takes()) {
            val s = known[take.name] ?: shipment(take, Manifest.read(take, journal) ?: continue)
            known[take.name] = s
            s.next()?.let { return it }
            if (s.whole || !aside.busy(take.name)) {
                settled += take.name
                known -= take.name
            }
        }
        return null
    }

    /** Des fichiers mis de côté devront être réessayés plus tard. */
    @Synchronized
    fun later(): Boolean = aside.any()

    private fun takes() = root.listFiles { f -> f.isDirectory && f.name !in settled && Names.dateOf(f.name) != null }
        .orEmpty().sortedByDescending { it.name }

    /** Prises entières sur cet ordinateur, d'après ses confirmations, et encore sur ce téléphone. */
    fun arrivedHere(): List<String> = root.listFiles { f -> f.isDirectory && Names.dateOf(f.name) != null }.orEmpty()
        .filter { Receipts(it, computer, journal).has(Receipts.WHOLE) }.map { it.name }

    /** L'ordinateur dit ne plus avoir cette prise. Vrai si elle passait jusqu'ici pour arrivée en entier. */
    @Synchronized
    fun gone(take: String): Boolean {
        val receipts = Receipts(File(root, take), computer, journal)
        val arrived = receipts.has(Receipts.WHOLE)
        receipts.forget()
        known -= take
        settled -= take
        return arrived
    }

    /** « Renvoyer » : la prise repart en entier. Faux si sa vidéo ne se lit pas. */
    @Synchronized
    fun again(take: String, app: String): Boolean {
        val dir = File(root, take)
        if (!File(dir, Names.video(take)).exists()) return false
        if (Manifest.read(dir, journal) == null) Manifest.close(dir, app, journal) { 0 } // prise d'avant les listes
        gone(take)
        return File(dir, Shipment.AGAIN).let { it.exists() || it.createNewFile() }
    }

    /** Le dossier de cette prise a été recréé là-bas en cours d'envoi. */
    @Synchronized
    fun recreated(take: String) { known[take]?.lost() }

    /** Note la réponse de l'ordinateur. Vrai si la prise entière vient d'arriver. */
    @Synchronized
    fun answered(p: Parcel, answer: Answer): Boolean {
        val s = known[p.take] ?: return false
        when (answer) {
            Answer.Kept -> {
                val before = s.whole
                s.kept(p)
                return s.whole && !before
            }
            is Answer.Refused -> aside.refused(p.path)
            else -> aside.stumbled(p.path)
        }
        return false
    }
}
