package org.temoin.envoi

import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import java.io.File

/** Un envoi à faire. [heavy] : haute qualité. [whole] : vidéo entière d'un bloc, qui ne part jamais hors du Wi-Fi. */
class Parcel internal constructor(
    val take: String, val name: String, val path: String, val content: Content, internal val receipt: String,
    internal val heavy: Boolean = false, internal val whole: Boolean = false,
) {
    /** Commencé en Wi-Fi, il n'a plus le droit de continuer. */
    internal fun forbidden(allowed: Allowed) =
        whole && allowed != Allowed.ALL || heavy && allowed == Allowed.LIGHT_ONLY
}

/** Ce qu'une réponse de l'ordinateur vient d'achever : rien, la prise en copie légère, ou la prise entière. */
enum class Arrival { NONE, LIGHT, WHOLE }

/**
 * Tout ce qui attend de partir vers un ordinateur. La prise en cours passe seule ; puis les autres. [allowed] : sur les
 * données mobiles, la haute qualité attend si la copie légère la remplace, sauf autre choix de la personne.
 */
class Outbox(
    private val root: File, private val computer: String, private val journal: Journal,
    private val allowed: () -> Allowed = { Allowed.ALL }, private val now: () -> Long = System::currentTimeMillis,
) {
    private val aside = SetAside(now)
    private val known = HashMap<String, Shipment>()

    /** Prises où il ne reste rien à envoyer : inutile de les relire. */
    private val settled = HashSet<String>()
    private var followed: Pair<String, Shipment>? = null

    /** La prise qui commence, et sa liste telle qu'elle est en mémoire. */
    @Synchronized
    fun follow(take: File, list: Manifest, light: Manifest? = null) {
        val s = shipment(take, list, light)
        known[take.name] = s
        settled -= take.name
        followed = take.name to s
    }

    private fun shipment(take: File, list: Manifest, light: Manifest?) =
        Shipment(take, list, light, Receipts(take, computer, journal), aside, now)

    /** Relit une prise finie, avec sa copie légère si elle est encore là. */
    private fun load(take: File): Shipment? = Manifest.read(take, journal)?.let { list ->
        val light = File(take, Names.LIGHT_DIR).takeIf { it.isDirectory }?.let { Manifest.read(it, journal) }
        shipment(take, list, light)
    }

    /** Prise suivie et durée déjà à l'abri depuis son début, en microsecondes. */
    @Synchronized
    fun safe(): Pair<String, Long>? = followed?.let { (name, s) -> name to s.safeUntilUs() }

    @Synchronized
    fun next(): Parcel? {
        val allowed = allowed() // une seule fois : le réseau peut changer pendant la recherche
        followed?.let { (_, s) -> if (!s.list.finished) return s.next(allowed) }
        // Avant toute haute qualité, ce qui n'est encore à l'abri nulle part, prises plus anciennes comprises.
        if (allowed == Allowed.LIGHT_FIRST) first(Allowed.LIGHT_ONLY)?.let { return it }
        return first(allowed)
    }

    private fun first(allowed: Allowed): Parcel? {
        for (take in takes()) {
            val s = known[take.name] ?: load(take) ?: continue
            known[take.name] = s
            s.next(allowed)?.let { return it }
            if (!s.unfinished()) {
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

    /** Prises à l'abri sur cet ordinateur, d'après ses confirmations, et encore sur ce téléphone. */
    fun arrivedHere(): List<String> = root.listFiles { f -> f.isDirectory && Names.dateOf(f.name) != null }.orEmpty()
        .filter { t -> Receipts(t, computer, journal).let { it.has(Receipts.WHOLE) || it.has(Receipts.LIGHT) } }
        .map { it.name }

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

    /** Note la réponse de l'ordinateur, et dit ce qui vient d'arriver en entier. */
    @Synchronized
    fun answered(p: Parcel, answer: Answer): Arrival {
        val s = known[p.take] ?: return Arrival.NONE
        when (answer) {
            Answer.Kept -> {
                val (whole, light) = s.whole to s.lightWhole
                s.kept(p)
                if (s.whole && !whole) return Arrival.WHOLE
                if (s.lightWhole && !light) return Arrival.LIGHT
            }
            is Answer.Refused -> aside.refused(p.path)
            // Plus grosse que la place qui reste là-bas : il se dirait prêt, et elle repartirait sans fin.
            Answer.Full -> if (p.whole) aside.refused(p.path) else aside.stumbled(p.path)
            else -> aside.stumbled(p.path)
        }
        return Arrival.NONE
    }
}
