package org.temoin.envoi

import org.temoin.contrat.Listed
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import java.io.File

/**
 * Une prise vue par l'envoi : sa vidéo en haute qualité, sa copie légère s'il y en a une, et ce que l'ordinateur en a
 * confirmé. En Wi-Fi, la haute qualité part devant tant qu'elle suit la prise ; dès qu'elle prend du retard, la copie
 * légère la double. Sur les données mobiles ([Allowed]), la haute qualité attend le Wi-Fi, ou seulement la fin de la
 * prise, si la copie légère montre la même chose ; ce qu'elle ne montre pas part quand même, pour ne rien perdre.
 */
internal class Shipment(
    private val dir: File, val list: Manifest, light: Manifest?, private val receipts: Receipts,
    private val aside: SetAside, private val now: () -> Long,
) {
    private val again = File(dir, AGAIN)
    private val high = Track(list, "", "${Names.PIECES_DIR}/", receipts, now)
    private val light = light?.let { Track(it, "${Names.LIGHT_DIR}/", "${Names.LIGHT_DIR}/", receipts, now) }
    private val cover = Cover(high, this.light)

    val whole get() = receipts.has(Receipts.WHOLE)
    val lightWhole get() = receipts.has(Receipts.LIGHT)

    /**
     * Reste-t-il quelque chose qui devra partir un jour, maintenant ou en Wi-Fi ? Seule question qui permette d'oublier
     * une prise : « rien ne peut partir maintenant » peut changer l'instant d'après.
     */
    fun unfinished() = !whole && (again.exists() || aside.busy(dir.name) || onlyListLeft() ||
        high.unsent(dir).any { it.second.exists() })

    private fun onlyListLeft() = list.finished && list.pieces().isNotEmpty() && high.allKept()

    /** Jusqu'où tout est à l'abri depuis le début, dans une qualité ou dans l'autre. */
    fun safeUntilUs(): Long = cover.safeUntilUs()

    /** Ce qui peut partir, dans l'ordre. */
    private fun waiting(allowed: Allowed): Sequence<Parcel> {
        if (again.exists()) return if (allowed == Allowed.ALL) wholeAgain() else emptySequence()
        val pieces = high.unsent(dir)
        // Vidéo gardée ici, morceaux déjà supprimés : sa liste seule ne servirait à rien.
        if (list.pieces().isEmpty() || high.sure == 0 && pieces.none { it.second.exists() }) return emptySequence()
        // Filmée sans copie légère, avant que la personne ne choisisse d'attendre le Wi-Fi.
        if (light == null && list.finished && allowed == Allowed.LIGHT_ONLY) return emptySequence()
        return sequence {
            if (light == null || allowed == Allowed.HIGH_ONLY) {
                high.dueList()?.let { yield(listParcel(high, it)) }
                yieldAll(heavy(pieces) { false })
                return@sequence
            }
            // Rien d'autre avant que l'ordinateur ne connaisse la haute qualité : coupé juste après, il ferait sa vidéo
            // de la copie légère sans rien savoir de l'autre, et s'en méfierait. Refusée, elle ne retient personne.
            if (light.list.pieces().isNotEmpty() && !high.known()) {
                val first = high.announcement()?.let { listParcel(high, it, open = true) } ?: return@sequence
                yield(first)
                if (!aside.unwanted(first.path)) return@sequence
            }
            val follows = allowed == Allowed.ALL && pieces.take(FOLLOWS + 1).count() <= FOLLOWS
            if (!list.finished) high.dueList()?.let { yield(listParcel(high, it)) }
            // Prise finie sans réseau : annoncer la haute qualité avant la copie légère, sans dire qu'elle est finie.
            // Sinon l'ordinateur ne saurait plus, à son arrivée, qu'elle vient bien de la même prise.
            if (list.finished && light.waits(dir)) high.announcement()?.let { yield(listParcel(high, it, open = true)) }
            if (follows) yieldAll(heavy(pieces) { false })
            light.dueList()?.let { yield(listParcel(light, it)) }
            for ((_, f) in light.unsent(dir)) if (f.exists()) yield(parcel(light.path(f.name), Content.of(f)))
            // La fin de la prise s'annonce après la copie légère : arrivée ensuite, l'ordinateur s'en méfierait.
            if (list.finished) high.dueList()?.let { yield(listParcel(high, it)) }
            // Pendant la prise, la copie légère a tout le réseau : c'est elle qui met les dernières secondes à l'abri.
            val waits = allowed == Allowed.LIGHT_ONLY || allowed == Allowed.LIGHT_FIRST && !list.finished
            if (!follows) yieldAll(heavy(pieces, if (waits) cover.byLight() else { _ -> false }))
        }
    }

    /** La haute qualité, sauf ce qui [waits] le Wi-Fi. */
    private fun heavy(pieces: Sequence<Pair<Listed, File>>, waits: (Listed) -> Boolean) = pieces.mapNotNull { (p, f) ->
        when {
            waits(p) -> null // sans regarder le fichier : dehors, des milliers attendent
            !f.exists() -> null
            else -> parcel(high.path(f.name), Content.of(f), f.name, heavy = true)
        }
    }

    /** « Renvoyer » : les morceaux n'existent plus, la vidéo entière part d'un bloc, après sa liste. */
    private fun wholeAgain(): Sequence<Parcel> = sequence {
        val video = File(dir, Names.video(dir.name))
        if (!video.exists()) return@sequence
        if (!receipts.has(LIST_AGAIN)) yield(parcel(Manifest.NAME, Content.of(list.bytesWithWhole(video)), LIST_AGAIN))
        if (!receipts.has(video.name)) yield(parcel(video.name, Content.of(video), whole = true))
    }

    /** Le dossier de cette prise vient d'être recréé là-bas : les confirmations d'avant ne valent plus rien. */
    fun lost() {
        receipts.forget()
        high.restart()
        light?.restart()
        cover.restart()
    }

    fun next(allowed: Allowed): Parcel? = waiting(allowed).firstOrNull { aside.ready(it.path) }
        ?: waiting(allowed).firstOrNull { aside.onlyStumbled(it.path) }

    private fun parcel(
        path: String, content: Content, receipt: String = path, heavy: Boolean = false, whole: Boolean = false,
    ) = Parcel(dir.name, path, "${Computer.ROOT}/${dir.name}/$path", content, receipt, heavy, whole)

    private fun listParcel(t: Track, receipt: String, open: Boolean = false) =
        parcel(t.listPath, Content.of(t.list.bytes(open)), receipt)

    fun kept(p: Parcel) {
        receipts.add(p.receipt)
        aside.succeeded(p.path)
        listOfNotNull(high, light).firstOrNull { it.listPath == p.name }?.listKept(p.content.size)
        if (again.exists()) {
            if (!receipts.has(LIST_AGAIN) || !receipts.has(Names.video(dir.name))) return
            receipts.add(Receipts.WHOLE)
            again.delete()
            return
        }
        if (!list.finished || !receipts.has(high.receipt(list.pieces().size))) return
        if (high.allKept()) receipts.add(Receipts.WHOLE)
        val end = list.pieces().last().endUs
        if (light?.complete() == true && safeUntilUs() >= end - Cover.SEAM_US) receipts.add(Receipts.LIGHT)
    }

    companion object {
        /** Présent dans le dossier d'une prise que la personne a demandé de renvoyer. */
        const val AGAIN = "a-renvoyer"
        private const val LIST_AGAIN = "liste entière"

        /** Morceaux de retard permis à la haute qualité avant que la copie légère ne passe devant : quatre secondes. */
        private const val FOLLOWS = 2
    }
}

/** L'une des deux vidéos d'une prise. [home] : dossier de sa liste ; [folder] : dossier de ses morceaux. */
internal class Track(
    val list: Manifest, home: String, private val folder: String, private val receipts: Receipts,
    private val now: () -> Long,
) {
    val listPath = home + Manifest.NAME
    private var listAt = 0L
    private var listBytes = 0L

    /** Nombre de morceaux confirmés sans aucun trou depuis le début. */
    var sure = 0
        private set

    fun path(name: String) = folder + name

    /** Les morceaux de la haute qualité sont notés sous leur seul nom, comme avant la copie légère. */
    fun has(p: Listed) = receipts.has(p.name.takeIf { folder == "${Names.PIECES_DIR}/" } ?: path(p.name))

    fun restart() {
        sure = 0
        listAt = 0
    }

    /** Morceaux pas encore confirmés, anciens d'abord. Leur fichier peut ne plus être là. */
    fun unsent(take: File): Sequence<Pair<Listed, File>> {
        val pieces = list.pieces()
        while (sure < pieces.size && has(pieces[sure])) sure++
        return pieces.asSequence().drop(sure).filter { !has(it) }.map { it to File(take, path(it.name)) }
    }

    fun allKept() = list.pieces().all(::has)

    fun receipt(pieces: Int) = open(pieces) + if (list.finished) " fin" else ""
    private fun open(pieces: Int) = "$listPath $pieces"

    /** Confirmation attendue pour une liste finie envoyée comme si la prise durait encore ; null si déjà dit. */
    fun announcement(): String? {
        val n = list.pieces().size
        return open(n).takeIf { !receipts.has(it) && !receipts.has(receipt(n)) }
    }

    /** L'ordinateur a-t-il déjà reçu cette liste, même plus courte ? */
    fun known() = receipts.hasAny("$listPath ")

    /** Reste-t-il quelque chose de cette vidéo à envoyer ? */
    fun waits(take: File) = dueList() != null || unsent(take).any { it.second.exists() }

    /** Elle montre quelque chose, et sa liste finie est arrivée. */
    fun complete() = list.finished && list.pieces().isNotEmpty() && receipts.has(receipt(list.pieces().size))

    /** Confirmation attendue pour la liste si elle doit partir maintenant, null sinon. */
    fun dueList(): String? {
        val pieces = list.pieces()
        val receipt = receipt(pieces.size)
        if (pieces.isEmpty() || receipts.has(receipt)) return null
        // Elle grossit : pendant la prise, elle coûterait sinon autant que la vidéo elle-même.
        val tooSoon = now() - listAt < maxOf(LIST_EVERY_MS, listBytes / LIST_BYTES_PER_MS)
        return receipt.takeIf { list.finished || !tooSoon }
    }

    fun listKept(bytes: Long) {
        listAt = now()
        listBytes = bytes
    }

    private companion object {
        const val LIST_EVERY_MS = 4_000L
        const val LIST_BYTES_PER_MS = 5L
    }
}

/**
 * Jusqu'où une prise est à l'abri, avec ses deux vidéos réunies. Elles sont coupées presque aux mêmes instants, mais
 * pas à l'image près : un écart de moins d'une demi-seconde n'est pas un trou.
 */
internal class Cover(private val high: Track, private val light: Track?) {
    private var untilUs = 0L
    private var h = 0
    private var l = 0

    fun restart() {
        untilUs = 0
        h = 0
        l = 0
    }

    fun safeUntilUs(): Long {
        val full = high.list.pieces()
        val small = light?.list?.pieces().orEmpty()
        while (true) {
            while (h < full.size && passed(full[h])) h++
            while (l < small.size && passed(small[l])) l++
            val next = full.getOrNull(h)?.takeIf(high::has)
                ?: small.getOrNull(l)?.takeIf { light!!.has(it) && follows(it, full.getOrNull(h)) }
                ?: return untilUs
            untilUs = next.endUs
        }
    }

    private fun passed(p: Listed) = p.endUs <= untilUs + if (untilUs == 0L) 0 else SEAM_US

    /** Rien n'a été filmé entre ce qui est à l'abri et ce morceau léger : il le touche, ou la caméra s'était tue. */
    private fun follows(p: Listed, firstMissing: Listed?) =
        p.startUs <= untilUs + SEAM_US || firstMissing != null && firstMissing.startUs >= p.startUs - SEAM_US

    /**
     * La copie légère montre-t-elle tout un morceau, ou va-t-elle le montrer dans un instant ? Si elle décroche de plus
     * de six secondes, on ne l'attend plus. Sa liste, parfois longue, n'est lue qu'une fois.
     */
    fun byLight(): (Listed) -> Boolean {
        val list = light?.list ?: return { false }
        val small = list.pieces()
        val reached = small.lastOrNull()?.endUs ?: 0
        val soon = if (list.finished) Long.MAX_VALUE else maxOf(reached, (high.list.pieces().last().endUs) - LATE_US)
        return { it.endUs > soon || shows(small, it) }
    }

    private fun shows(small: List<Listed>, p: Listed): Boolean {
        var i = small.binarySearchBy(p.startUs) { it.startUs }.let { if (it >= 0) it else maxOf(0, -it - 2) }
        var shown = 0L
        while (i < small.size && small[i].startUs < p.endUs) {
            shown += maxOf(0, minOf(small[i].endUs, p.endUs) - maxOf(small[i].startUs, p.startUs))
            i++
        }
        return shown > 0 && shown >= p.durationUs - SEAM_US
    }

    companion object {
        const val SEAM_US = 500_000L
        private const val LATE_US = 6_000_000L
    }
}
