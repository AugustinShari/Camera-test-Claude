package org.temoin.capture

import android.util.Size
import org.temoin.contrat.Journal
import org.temoin.media.Piece
import org.temoin.media.SegmentMuxer
import java.io.File

/**
 * Où vont les morceaux de la copie légère, et la fin de celle-ci : prise finie, ou copie abandonnée en route. [width] :
 * largeur voulue de l'image.
 */
class LightOutput(val folder: File, val width: Int, val onPiece: (Piece) -> Unit, val onEnd: () -> Unit)

/**
 * La copie légère d'une prise : petite image, tirée de la vraie vidéo ([source]), même son. Elle suffit à mettre la
 * scène à l'abri dans la rue, en attendant le Wi-Fi. Au premier ennui elle s'arrête pour de bon, sans jamais gêner la
 * vraie vidéo : la haute qualité part alors à sa place.
 */
internal class LightCopy(
    from: Size, most: Int, private val muxer: SegmentMuxer, journal: Journal, private val onEnd: () -> Unit,
    onDead: () -> Unit,
) {
    private val frames = FrameCount()
    private val size = Size(width(from.width, most), height(from.width, from.height, most))
    private val encoder = VideoEncoder(size, muxer, null, frames, journal, {}, { onDead() }, light = true)

    /** Arrêtée d'elle-même. Déclaré avant l'image, dont le fil peut échouer aussitôt. */
    @Volatile var dead = false
        private set
    private val image = SmallImage(size, encoder.surface, journal) {
        dead = true
        onDead()
    }

    /** À brancher sur la vraie vidéo. */
    val source: Encoded get() = image

    @Volatile private var lastPieceNs = System.nanoTime()

    /** Un morceau de plus est fini. */
    fun advanced() { lastPieceNs = System.nanoTime() }

    /** Plus aucun morceau depuis longtemps, alors que la caméra donne des images depuis [linkedNs]. */
    fun stuck(linkedNs: Long) = System.nanoTime() - maxOf(lastPieceNs, linkedNs) > STUCK_NS

    fun endAt(us: Long) = muxer.endAt(us)

    /** Dernières images écrites. Le son, lui, peut encore arriver jusqu'à [close]. */
    fun finish(waitMs: Long) {
        // Bloquée : la fin de la prise n'attend pas une seconde fois.
        if (image.finish(waitMs)) encoder.finish(waitMs) else image.abandon { encoder.abandon() }
    }

    fun close() {
        muxer.finish()
        onEnd()
    }

    fun abandon() {
        image.abandon { encoder.abandon() }
        close()
    }

    override fun toString() = "$frames"

    companion object {
        /** Un morceau dure deux secondes, et attend parfois son son trois de plus. */
        private const val STUCK_NS = 10_000_000_000L

        /** [most] points de large au plus. Avec le son : environ 0,8 Mbit/s pour 640, 2,9 pour 1280. */
        fun width(full: Int, most: Int) = minOf(most, full) and -2

        /** Mêmes proportions que la vraie vidéo. Les encodeurs veulent un nombre pair. */
        fun height(fullWidth: Int, fullHeight: Int, most: Int) = width(fullWidth, most) * fullHeight / fullWidth and -2
    }
}

/** Le diagnostic distingue ce qui arrive à la copie légère. */
internal class LightJournal(private val journal: Journal) : Journal {
    override fun note(topic: String, text: String, error: Throwable?) =
        journal.note("$topic (copie légère)", text, error)
}
