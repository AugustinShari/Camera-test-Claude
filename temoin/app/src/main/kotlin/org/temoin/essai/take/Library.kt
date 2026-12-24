package org.temoin.essai.take

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import org.temoin.contrat.Journal
import org.temoin.contrat.Names
import org.temoin.media.Piece
import org.temoin.media.TakeVideo
import java.io.File
import java.time.LocalDateTime

/** Une vidéo terminée. */
data class Video(val take: String, val at: LocalDateTime, val file: File, val durationMs: Long)

/** Les vidéos de Témoin, et elles seules : un dossier par prise, dans l'espace privé de l'application. */
class Library(private val root: File, private val journal: Journal) {
    fun create(take: String): File = File(File(root, take), Names.PIECES_DIR).apply { mkdirs() }

    fun finish(take: String, pieces: List<Piece>): File = TakeVideo.assemble(File(root, take), pieces, journal)

    /** Rien n'a été filmé : ne pas laisser une prise vide, qui passerait pour une vraie. */
    fun discardEmpty(take: String) {
        val dir = File(root, take)
        if (!TakeVideo.hasPieces(dir) && !video(dir).exists()) dir.deleteRecursively()
    }

    /** Prises interrompues (téléphone éteint, application arrêtée) : leur vidéo est refaite avec ce qui a été gardé. */
    fun recover(filming: () -> String?) {
        for (dir in takes()) {
            // Vidéo présente avec ses morceaux : application arrêtée avant leur contrôle, à refaire aussi.
            val pieces = TakeVideo.hasPieces(dir)
            if (!pieces && video(dir).exists() || dir.name == filming()) continue
            if (!pieces) {
                journal.note("reprise", "${dir.name} : rien n'avait été filmé")
                dir.deleteRecursively()
                continue
            }
            try {
                TakeVideo.assemble(dir, emptyList(), journal)
                journal.note("reprise", "${dir.name} : prise interrompue, vidéo refaite")
            } catch (e: Exception) { // les morceaux restent : nouvel essai à la prochaine ouverture
                journal.note("reprise", "${dir.name} : vidéo pas encore refaite", e)
            }
        }
    }

    /** De la plus récente à la plus ancienne. */
    fun videos(): List<Video> = takes().filter { video(it).exists() }.sortedByDescending { it.name }
        .map { Video(it.name, Names.dateOf(it.name)!!, video(it), duration(video(it))) }

    fun picture(video: Video): Bitmap? =
        read(video.file) { it.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320) }

    private fun duration(f: File) =
        read(f) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() } ?: 0

    private fun <T> read(f: File, what: (MediaMetadataRetriever) -> T?): T? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(f.path)
            what(r)
        } catch (e: RuntimeException) { // vidéo illisible : elle reste dans la liste, avec son diagnostic
            journal.note("vidéos", "${f.name} illisible", e)
            null
        } finally {
            r.release()
        }
    }

    private fun takes() = root.listFiles { f -> f.isDirectory && Names.dateOf(f.name) != null }.orEmpty().toList()
    private fun video(take: File) = File(take, Names.video(take.name))
}
