package org.temoin.essai.take

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import org.temoin.envoi.Allowed
import org.temoin.envoi.Receipts
import org.temoin.media.Piece
import org.temoin.media.TakeVideo
import java.io.File
import java.time.LocalDateTime

/**
 * Où se trouve une vidéo, de la plus sûre à la moins sûre. [LIGHT] : l'ordinateur en a une copie légère, la haute
 * qualité attend le Wi-Fi.
 */
enum class Whereabouts { SAFE, LIGHT, WAITING, PHONE_ONLY }

/** Une vidéo terminée. */
data class Video(
    val take: String, val at: LocalDateTime, val file: File, val durationMs: Long,
    val where: Whereabouts = Whereabouts.PHONE_ONLY,
    /** Encore en morceaux : pourquoi. Null, elle est faite. */
    val unfinished: Unfinished? = null,
)

/**
 * Les vidéos de Témoin, et elles seules : un dossier par prise, dans l'espace privé de l'application. Les morceaux
 * restent jusqu'à leur arrivée sur l'ordinateur ; la vidéo, elle, reste toujours. [computer] : celui qui est relié.
 * [fell] : Témoin est-il tombé en panne depuis cette heure ?
 */
class Library(
    private val root: File, val app: String, private val journal: Journal, private val computer: () -> String?,
    fell: (Long) -> Boolean = { false },
) {
    private val one = OneVideo(app, journal, fell)

    private fun linked() = computer() != null

    /** L'ordinateur relié en a au moins une copie légère entière. */
    private fun light(take: String) = computer()?.let { Receipts.light(folder(take), it) } ?: false

    fun folder(take: String) = File(root, take)

    /**
     * Prépare une prise : le dossier des morceaux et leur liste encore vide, puis les mêmes pour la copie légère. Sans
     * ordinateur relié elle ne servirait à personne : null, et la batterie est épargnée. [light] : la personne en veut.
     */
    fun create(take: String, light: Boolean): Pair<Manifest, Manifest?> {
        val dir = folder(take)
        pieces(dir).mkdirs()
        val small = light(dir).takeIf { light && linked() && it.mkdirs() } // avant la liste de la prise, qui l'annonce
        return Manifest.begin(dir, app, journal) to small?.let { Manifest.begin(it, app, journal) }
    }

    fun pieces(take: File) = File(take, Names.PIECES_DIR)
    fun light(take: File) = File(take, Names.LIGHT_DIR)

    fun finish(take: String, pieces: List<Piece>): File =
        folder(take).let { one.make(it, pieces, keep(it, pieces)) { true } }

    /**
     * Place à laisser en faisant la vidéo. Tant que tout n'est pas arrivé sur l'ordinateur, les morceaux restent
     * aussi : il doit encore y avoir de quoi filmer. Sinon ils partent aussitôt, et rendent la place prise.
     */
    private fun keep(take: File, pieces: List<Piece>) =
        if (!linked() || Receipts.whole(take)) ROOM else toFilm(pieces.sumOf { it.file.length() })

    /**
     * Supprime les morceaux devenus inutiles : vidéo faite, et arrivée sur l'ordinateur. [justMade] : elle vient d'être
     * faite, et sans ordinateur relié ils ne serviront pas. Plus tard, ils restent : un ordinateur retiré puis relié
     * doit encore recevoir ce qui l'attendait.
     */
    @Synchronized
    fun tidy(take: String, justMade: Boolean = false) {
        val dir = folder(take)
        if (!TakeVideo.hasPieces(dir)) return
        // Arrivée en entier, elle n'a plus besoin de sa copie légère : c'est de la place pour faire la vidéo.
        if (Receipts.whole(dir)) light(dir).deleteRecursively()
        if (!video(dir).exists()) return
        // Téléphone éteint avant la fin de ce rangement : la marque dit de le finir à la prochaine ouverture.
        val mark = File(dir, USELESS)
        if (linked()) mark.delete() else if (justMade) mark.createNewFile()
        if (!Receipts.whole(dir) && !mark.exists()) return
        try {
            light(dir).deleteRecursively() // d'abord : elle ne survit jamais seule, sans que personne ne la range
            TakeVideo.removePieces(dir, listed(dir), journal)
        } catch (e: Exception) { // illisible : tout est gardé
            journal.note("assemblage", "$take : contrôle impossible, morceaux gardés", e)
        } catch (e: OutOfMemoryError) { // prise très longue
            journal.note("assemblage", "$take : trop longue pour être contrôlée, morceaux gardés", e)
        }
        mark.delete()
    }

    /**
     * Supprime une vidéo et tout ce qui va avec, sur ce téléphone seulement. Vrai si elle n'y est plus. Le dossier perd
     * d'abord son nom : téléphone éteint au milieu, il n'en reste pas une moitié qui passerait pour une prise coupée.
     */
    @Synchronized
    fun delete(take: String): Boolean {
        val dir = folder(take)
        val gone = File(root, GONE + take)
        if (!dir.renameTo(gone)) {
            journal.note("suppression", "$take : dossier introuvable ou bloqué")
            return !dir.exists()
        }
        val done = gone.deleteRecursively()
        journal.note("suppression", "$take : ${if (done) "supprimée" else "à finir à la prochaine ouverture"}")
        return true
    }

    /** Rien n'a été filmé : ne pas laisser une prise vide, qui passerait pour une vraie. */
    fun discardEmpty(take: String) {
        val dir = folder(take)
        if (!TakeVideo.hasPieces(dir) && !video(dir).exists()) dir.deleteRecursively()
    }

    /** Prises interrompues (téléphone éteint, application arrêtée) : liste refermée, vidéo refaite. Pas en filmant. */
    fun recover(filming: () -> String?) {
        root.listFiles { f -> f.name.startsWith(GONE) }.orEmpty().forEach { it.deleteRecursively() }
        for (dir in takes()) {
            if (dir.name == filming()) continue
            TakeVideo.finishRemoval(dir)
            if (!TakeVideo.hasPieces(dir)) {
                if (video(dir).exists()) continue
                journal.note("reprise", "${dir.name} : rien n'avait été filmé")
                dir.deleteRecursively()
                continue
            }
            val made = video(dir).exists()
            try {
                for (d in listOf(light(dir), dir)) if (d.isDirectory) {
                    Manifest.close(d, app, journal) { TakeVideo.durationUs(it, journal) }
                }
                tidy(dir.name)
                if (!made) {
                    val pieces = listed(dir)
                    one.make(dir, pieces, keep(dir, pieces)) { filming() == null }
                    journal.note("reprise", "${dir.name} : prise interrompue, vidéo refaite")
                }
            } catch (e: Exception) { // les morceaux restent : nouvel essai à la prochaine ouverture
                journal.note("reprise", "${dir.name} : vidéo pas encore refaite", e)
            }
            tidy(dir.name, justMade = !made)
        }
    }

    /**
     * Reste-t-il une prise à envoyer ? Une prise coupée compte, même avant que sa vidéo ne soit refaite. [allowed] :
     * ne compter que ce qui a le droit de partir ainsi.
     */
    fun waiting(allowed: Allowed = Allowed.ALL): Boolean = linked() && takes().any { toSend(it) && leaves(it, allowed) }

    /** Les mêmes règles que l'envoi, vues d'ici : sinon Android réveillerait Témoin pour rien, ou jamais. */
    private fun leaves(take: File, allowed: Allowed) = when {
        allowed == Allowed.ALL -> true
        Receipts.again(take) -> false
        allowed == Allowed.LIGHT_ONLY -> light(take).isDirectory && !light(take.name)
        else -> true
    }

    /** « Renvoyer » compte même si un ordinateur d'avant l'a eue : c'est le nouveau qui l'attend. */
    private fun toSend(take: File) = Receipts.again(take) || !Receipts.whole(take) && TakeVideo.hasPieces(take)

    /** Heure de la dernière prise encore à envoyer. */
    fun lastWaiting(): LocalDateTime? = takes().filter(::toSend)
        .mapNotNull { Names.dateOf(it.name) }.maxOrNull()

    private fun listed(take: File): List<Piece> = Manifest.read(take, journal)?.pieces().orEmpty()
        .map { Piece(File(pieces(take), it.name), it.startUs, it.durationUs) }

    /** De la plus récente à la plus ancienne. [filming] : la prise en cours, qui n'en est pas encore une. */
    fun videos(filming: String?): List<Video> = takes()
        .filter { it.name != filming && (video(it).exists() || TakeVideo.hasPieces(it)) }
        .sortedByDescending { it.name }.map { take ->
            val file = video(take)
            val made = file.exists()
            val pieces = if (made) emptyList() else listed(take)
            val ms = if (made) duration(file) else pieces.lastOrNull()?.let { (it.startUs + it.durationUs) / 1000 } ?: 0
            val why = if (made) null else one.why(take, pieces, keep(take, pieces))
            Video(take.name, Names.dateOf(take.name)!!, file, ms, where(take), why)
        }

    /** Cette prise attend-elle encore d'être une seule vidéo ? */
    fun pending(take: String) = folder(take).let { !video(it).exists() && TakeVideo.hasPieces(it) }

    /** Des prises attendent-elles encore d'être recollées ? */
    fun unfinished(filming: String?) =
        takes().any { it.name != filming && !video(it).exists() && TakeVideo.hasPieces(it) }

    fun where(take: String) = where(folder(take))

    /** Montrée à l'abri, même en copie légère, elle l'est encore autant : l'ordinateur a pu la perdre entre-temps. */
    fun stillAs(shown: Video) =
        shown.where !in listOf(Whereabouts.SAFE, Whereabouts.LIGHT) || where(shown.take) <= shown.where

    /** L'ordinateur relié l'a tout entière. Celui d'avant ne compte plus ; retiré sans être remplacé, il compte. */
    private fun safe(take: File) = computer()?.let { Receipts.whole(take, it) } ?: Receipts.whole(take)

    private fun where(take: File) = when {
        safe(take) -> Whereabouts.SAFE
        linked() && toSend(take) && light(take.name) -> Whereabouts.LIGHT
        linked() && toSend(take) -> Whereabouts.WAITING
        else -> Whereabouts.PHONE_ONLY
    }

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

    companion object {
        /** De quoi filmer encore, selon la taille de la vidéo : quelques secondes de film se terminent toujours. */
        internal fun toFilm(bytes: Long) = minOf(TO_FILM, LEAST + 4 * bytes)

        private const val GONE = "supprime-"
        private const val USELESS = "morceaux-inutiles"
        private const val ROOM = 20L * 1024 * 1024
        private const val LEAST = 200L * 1024 * 1024

        /** Huit minutes de film environ. */
        private const val TO_FILM = 1024L * 1024 * 1024
    }
}
