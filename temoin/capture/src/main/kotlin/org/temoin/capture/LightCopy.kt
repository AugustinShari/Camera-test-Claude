package org.temoin.capture

import android.util.Size
import org.temoin.contrat.Journal
import org.temoin.media.Piece
import org.temoin.media.SegmentMuxer
import java.io.File

/** Où vont les morceaux de la copie légère, et la fin de celle-ci : prise finie, ou copie abandonnée en route. */
class LightOutput(val folder: File, val onPiece: (Piece) -> Unit, val onEnd: () -> Unit)

/**
 * La copie légère d'une prise : petite image, même son. Elle suffit à mettre la scène à l'abri dans la rue, en
 * attendant le Wi-Fi. Au premier ennui elle s'arrête pour de bon, sans jamais gêner la vraie vidéo : la haute qualité
 * part alors à sa place.
 */
internal class LightCopy(
    size: Size, private val muxer: SegmentMuxer, clock: CameraClock, private val journal: Journal,
    private val onEnd: () -> Unit, onDead: () -> Unit,
) {
    private val frames = FrameCount()
    private val encoder = VideoEncoder(size, muxer, clock, frames, journal, {}, { onDead() }, light = true)
    val surface get() = encoder.surface

    /** Depuis combien de temps plus aucune image n'en sort. */
    val silentNs get() = System.nanoTime() - encoder.lastImageNs

    fun requestKeyFrame() = encoder.requestKeyFrame()

    fun endAt(us: Long) = muxer.endAt(us)

    /** Dernières images écrites. Le son, lui, peut encore arriver jusqu'à [close]. */
    fun finish(waitMs: Long) = encoder.finish(waitMs)

    fun close() {
        muxer.finish()
        onEnd()
    }

    fun abandon() {
        encoder.abandon()
        close()
    }

    override fun toString() = "$frames"
}

/** Le diagnostic distingue ce qui arrive à la copie légère. */
internal class LightJournal(private val journal: Journal) : Journal {
    override fun note(topic: String, text: String, error: Throwable?) =
        journal.note("$topic (copie légère)", text, error)
}
