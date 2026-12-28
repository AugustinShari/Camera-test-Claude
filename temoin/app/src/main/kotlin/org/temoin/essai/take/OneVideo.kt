package org.temoin.essai.take

import org.temoin.contrat.Journal
import org.temoin.media.Piece
import org.temoin.media.TakeVideo
import java.io.File
import java.io.IOException

/** Pourquoi une prise est encore en morceaux : bientôt faite, place à libérer, ou trop longue pour ce téléphone. */
enum class Unfinished { SOON, ROOM, TOO_LONG }

/**
 * Fait d'une prise une seule vidéo, une à la fois : deux ensemble se prendraient la place vérifiée par l'autre.
 * [fell] : Témoin est-il tombé en panne depuis cette heure, d'après Android ?
 */
internal class OneVideo(private val app: String, private val journal: Journal, private val fell: (Long) -> Boolean) {
    class NoRoom(bytes: Long) : IOException("il faut ${bytes / 1_000_000} Mo libres")
    class TooLong(cause: Throwable? = null) : IOException("prise trop longue pour la mémoire de ce téléphone", cause)

    /** Une prise commence : elle a besoin de la place et du téléphone. */
    class Yielded : IOException("laissée pour une prise qui commence")

    /**
     * [keep] : place à laisser libre. [go] : faux dès qu'il faut s'arrêter. Une prise très longue peut remplir la
     * mémoire et faire tomber Témoin, qui recommencerait à chaque ouverture : au troisième plantage, il attend la
     * version suivante. Fermé par Android ou batterie vide, il recommence.
     */
    @Synchronized
    fun make(dir: File, pieces: List<Piece>, keep: Long, go: () -> Boolean): File {
        // Reste d'un essai interrompu : il prendrait pour toujours la place qu'il faut à celui-ci.
        fun clean() = parts(dir).forEach { it.delete() }
        clean()
        val note = File(dir, NOTE)
        val (falls, underway) = read(note)
        val n = falls + if (underway && fell(note.lastModified())) 1 else 0
        if (n >= MOST_FALLS) {
            note.writeText("$app\t$n")
            throw TooLong()
        }
        val size = size(pieces)
        if (dir.usableSpace < size + keep) throw NoRoom(size + keep)
        if (!go()) throw Yielded()
        note.writeText("$app\t$n\t$UNDERWAY")
        var left = n
        try {
            return TakeVideo.assemble(dir, pieces, journal) { if (!go()) throw Yielded() }
        } catch (e: OutOfMemoryError) {
            left = MOST_FALLS
            throw TooLong(e)
        } finally { // réussie, ou arrêtée sans danger : seul un plantage laisse « en cours »
            if (left == 0) note.delete() else note.writeText("$app\t$left")
            clean()
        }
    }

    fun why(dir: File, pieces: List<Piece>, keep: Long) = when {
        read(File(dir, NOTE)).first >= MOST_FALLS -> Unfinished.TOO_LONG
        // Ce qui est déjà écrit pendant l'assemblage n'est pas de la place qui manque.
        dir.usableSpace + parts(dir).sumOf { it.length() } < size(pieces) + keep -> Unfinished.ROOM
        else -> Unfinished.SOON
    }

    private fun parts(dir: File) = dir.listFiles { f -> f.name.endsWith(".mp4.part") }.orEmpty()
    private fun size(pieces: List<Piece>) = pieces.sumOf { it.file.length() }

    /** Plantages déjà comptés avec cette version, et si le dernier essai n'a jamais fini. */
    private fun read(note: File): Pair<Int, Boolean> {
        val said = if (note.exists()) note.readText().split('\t') else emptyList()
        if (said.firstOrNull() != app) return 0 to false
        return (said.getOrNull(1)?.toIntOrNull() ?: 0) to (said.getOrNull(2) == UNDERWAY)
    }

    private companion object {
        const val NOTE = "assemblage.txt"
        const val UNDERWAY = "en cours"
        const val MOST_FALLS = 3
    }
}
