package org.temoin.media

import org.temoin.Mp4Join
import org.temoin.contrat.Journal
import org.temoin.contrat.Names
import java.io.File
import java.io.IOException

/**
 * Une prise = une seule vidéo. Les morceaux sont recollés sans rien réencoder, avec le même assemblage que
 * l'ordinateur. La vidéo ne prend son nom qu'une fois entière.
 */
object TakeVideo {
    /** [onPiece] : appelé à chaque morceau ; une exception arrête tout. */
    fun assemble(take: File, pieces: List<Piece>, journal: Journal, onPiece: () -> Unit = {}): File {
        if (pieces.isEmpty()) throw IOException("aucun morceau à assembler")
        val began = System.nanoTime()
        val made = Mp4Join.join(pieces.map { Mp4Join.Piece(it.file, it.startUs) }, video(take)) { _, _ -> onPiece() }
        val first = made.first()
        journal.note(
            "assemblage",
            "${pieces.size} morceaux en ${(System.nanoTime() - began) / 1_000_000} ms : ${made.size} vidéo, " +
                "${first.durationMs} ms, ${first.width}x${first.height}, ${first.gaps} passages manquants " +
                "(${first.gapMs} ms), ${first.file.length() / 1000} ko",
        )
        return first.file
    }

    /** Supprime les morceaux, seulement si la vidéo contient bien toutes leurs images et tous leurs sons. */
    fun removePieces(take: File, pieces: List<Piece>, journal: Journal) {
        val before = pieces.map { Mp4Join.probe(it.file) }
        val after = Mp4Join.probe(video(take))
        val images = before.sumOf { it.videoSamples }
        val sounds = before.sumOf { it.audioSamples }
        val whole = pieces.isNotEmpty() && after.videoSamples == images && after.audioSamples == sounds
        journal.note(
            "assemblage",
            "${take.name} : ${after.videoSamples} images sur $images, ${after.audioSamples} sons sur $sounds, " +
                if (whole) "morceaux supprimés" else "MORCEAUX GARDÉS",
        )
        if (!whole) return
        // Le dossier perd d'abord son nom : téléphone éteint au milieu, il n'en reste pas une moitié qui partirait.
        val dir = File(take, Names.PIECES_DIR)
        if (dir.renameTo(File(take, LEAVING))) finishRemoval(take) else dir.deleteRecursively()
    }

    /** Finit une suppression coupée par une extinction. */
    fun finishRemoval(take: File) { File(take, LEAVING).let { if (it.exists()) it.deleteRecursively() } }

    fun hasPieces(take: File) =
        File(take, Names.PIECES_DIR).listFiles { f -> Names.isPiece(f.name) }.orEmpty().isNotEmpty()

    /** Durée d'un morceau, en microsecondes ; 0 s'il ne se lit pas. */
    fun durationUs(piece: File, journal: Journal): Long = try {
        Mp4Join.probe(piece).durationMs * 1000
    } catch (e: Exception) { // coupé en pleine écriture par une extinction brutale
        journal.note("reprise", "${piece.name} illisible", e)
        0
    }

    private const val LEAVING = "morceaux-supprimes"

    private fun video(take: File) = File(take, Names.video(take.name))
}
