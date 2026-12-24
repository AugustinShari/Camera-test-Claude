package org.temoin.media

import org.temoin.Mp4Join
import org.temoin.contrat.Journal
import org.temoin.contrat.Names
import java.io.File
import java.io.IOException

/**
 * Une prise = une seule vidéo. Les morceaux sont recollés sans rien réencoder, avec le même assemblage que
 * l'ordinateur ; ils ne sont supprimés qu'une fois la vidéo relue et sa durée vérifiée.
 */
object TakeVideo {
    /** Écart toléré entre les morceaux et la vidéo : le dernier son dépasse un peu la dernière image. */
    private const val TOLERANCE_MS = 1_000L

    /** [pieces] vide : prise interrompue (téléphone éteint, application arrêtée), on prend ce qui est sur le disque. */
    fun assemble(take: File, pieces: List<Piece>, journal: Journal): File {
        val dir = File(take, Names.PIECES_DIR)
        val sources = if (pieces.isNotEmpty()) pieces.map { Mp4Join.Piece(it.file, it.startUs) } else onDisk(dir)
        if (sources.isEmpty()) throw IOException("aucun morceau à assembler")
        val began = System.nanoTime()
        val made = Mp4Join.join(sources, File(take, Names.video(take.name)))
        val video = made.first()
        val expectedMs = sources.sumOf { Mp4Join.probe(it.file).durationMs }
        val foundMs = Mp4Join.probe(video.file).durationMs
        val whole = made.size == 1 && foundMs >= expectedMs - TOLERANCE_MS - sources.size * 40L
        journal.note(
            "assemblage",
            "${sources.size} morceaux en ${(System.nanoTime() - began) / 1_000_000} ms : ${made.size} vidéo, " +
                "$foundMs ms sur $expectedMs, ${video.width}x${video.height}, ${video.gaps} passages manquants " +
                "(${video.gapMs} ms), ${video.file.length() / 1000} ko" + if (whole) "" else " : MORCEAUX GARDÉS",
        )
        if (whole) dir.deleteRecursively()
        return video.file
    }

    fun hasPieces(take: File) = onDisk(File(take, Names.PIECES_DIR)).isNotEmpty()

    private fun onDisk(dir: File) = dir.listFiles { f -> Names.isPiece(f.name) }.orEmpty().sortedBy { it.name }
        .map { Mp4Join.Piece(it) }
}
