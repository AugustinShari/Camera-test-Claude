package org.temoin.media

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import org.temoin.contrat.Journal
import org.temoin.contrat.Names
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Découpe le flux encodé en petites vidéos MP4 autonomes, sans trou : chaque morceau commence sur une image clé, et le
 * précédent reste ouvert le temps de recevoir le son qui lui appartient. Un morceau ne prend son nom définitif qu'une
 * fois complet : un téléphone arraché laisse au pire un « .part », jamais une vidéo abîmée.
 */
class SegmentMuxer(
    private val dir: File,
    private val pieceUs: Long,
    /** Rotation à appliquer à la lecture, la même pour toute la prise. */
    private val rotation: Int,
    private var expectAudio: Boolean,
    private val journal: Journal,
    private val onProblem: (MuxProblem) -> Unit = {},
    private val origin: Origin = Origin(),
    /** Garder la place de la vidéo unique, assemblée à la fin à côté des morceaux. Sinon, filmer jusqu'au bout. */
    private val keepRoom: Boolean = true,
    private val onPiece: (Piece) -> Unit,
) {
    private class Open(val muxer: MediaMuxer, val part: File, val startUs: Long, val video: Int, val audio: Int) {
        var images = 0
        var sounds = 0
        var lastUs = startUs

        /** Heure de la première image du morceau suivant, si elle est connue. */
        var nextUs = 0L
    }

    private var videoFormat: MediaFormat? = null
    private var audioFormat: MediaFormat? = null
    private var current: Open? = null

    /** Morceaux coupés qui attendent la fin de leur son : il arrive parfois 3 s après l'image. */
    private val waiting = ArrayDeque<Open>()

    /** Sons arrivés avant la première image, qui met plus longtemps à être encodée : gardés, 2 s au plus. */
    private val early = ArrayDeque<Pair<ByteArray, Long>>()
    private var index = 0
    private var originUs = -1L
    private var nextCutUs = 0L
    private var firstKeyWithoutAudioUs = -1L
    private var lastSoundUs = Long.MIN_VALUE / 2

    /** Fin du son déjà rangé : il arrive avant l'image, et déborde donc souvent du morceau en cours. */
    private var soundEndUs = 0L
    private var endUs = Long.MAX_VALUE
    private var writtenBytes = 0L
    private var finished = false
    private var toldAtNs = 0L

    @Synchronized fun setVideoFormat(f: MediaFormat) { videoFormat = f }
    @Synchronized fun setAudioFormat(f: MediaFormat) { audioFormat = f }

    /** Micro indisponible : ne plus attendre le son, sinon aucune vidéo ne serait écrite. */
    @Synchronized fun disableAudio() { expectAudio = false }

    /** L'encodeur va être remplacé : ce qui est filmé est fermé tout de suite, la suite commence un nouveau morceau. */
    @Synchronized
    fun encoderLost() {
        closeWaiting()
        close(current)
        current = null
        videoFormat = null
    }

    /** La prise s'arrête à [us] : ce qui a été filmé ou entendu après ne compte plus. */
    @Synchronized fun endAt(us: Long) { endUs = us }

    /**
     * Vrai quand il ne manque plus qu'une image clé : pour couper le morceau en cours, ou pour ouvrir le premier. Des
     * encodeurs n'en donnent qu'une d'eux-mêmes : arrivée avant le son, elle est refusée, et rien ne s'ouvrirait.
     */
    @Synchronized fun cutDue(ptsUs: Long) = !finished && (current == null || ptsUs >= nextCutUs)

    /** Faux : cette image n'est pas enregistrée. Rien ne doit alors dire que ça filme. */
    @Synchronized
    fun writeVideo(buf: ByteBuffer, info: MediaCodec.BufferInfo): Boolean {
        // Une image en retard n'ouvre pas un morceau que personne ne fermerait.
        if (finished || info.presentationTimeUs > endUs) return false
        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        val pts = info.presentationTimeUs
        val cur = current
        if (cur == null) {
            if (!key || videoFormat == null || waitsForSound(pts)) return false
            current = open(pts)
        } else if (key && pts >= nextCutUs) {
            cur.nextUs = pts
            waiting += cur
            while (waiting.size > MAX_WAITING) close(waiting.removeFirst())
            current = null // si l'ouverture échoue, le morceau terminé ne doit pas rester aussi « en cours »
            try {
                current = open(pts)
            } catch (e: Exception) {
                closeWaiting()
                throw e
            }
        }
        val piece = current ?: return false
        piece.muxer.writeSampleData(piece.video, buf, info)
        piece.images++
        piece.lastUs = maxOf(piece.lastUs, pts)
        writeEarlySounds(piece)
        if (pts - lastSoundUs > SOUND_LATE_US) closeWaiting() // le son ne vient plus : ne pas attendre
        return true
    }

    /** Le son n'arrive pas : au-delà de 2 s, filmer sans lui plutôt que de ne rien enregistrer. */
    private fun waitsForSound(pts: Long): Boolean {
        if (!expectAudio || audioFormat != null) return false
        if (firstKeyWithoutAudioUs < 0) firstKeyWithoutAudioUs = pts
        if (pts - firstKeyWithoutAudioUs < 2_000_000) return true
        expectAudio = false
        journal.note("morceaux", "le son n'est pas venu en 2 s : la vidéo commence sans lui")
        return false
    }

    @Synchronized
    fun writeAudio(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        val pts = info.presentationTimeUs
        lastSoundUs = pts
        if (pts > endUs) return
        val cur = current ?: return keepEarly(buf, info)
        if (pts - cur.lastUs > pieceUs * 3) {
            // Plus d'images depuis longtemps (caméra perdue) : fermer ce qui est filmé plutôt que d'y empiler du son.
            closeWaiting()
            close(cur)
            current = null
            return
        }
        // Le morceau auquel ce son appartient ; ceux d'avant ont tout le leur.
        while (waiting.isNotEmpty() && pts >= (waiting.getOrNull(1) ?: cur).startUs) close(waiting.removeFirst())
        val target = waiting.firstOrNull() ?: cur
        if (pts < target.startUs || target.audio < 0) return
        target.muxer.writeSampleData(target.audio, buf, info)
        target.sounds++
        soundEndUs = pts + FRAME_US
    }

    private fun keepEarly(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (finished) return
        val sound = ByteArray(info.size)
        buf.position(info.offset)
        buf.get(sound)
        early += sound to info.presentationTimeUs
        while (info.presentationTimeUs - early.first().second > 2_000_000) early.removeFirst()
    }

    private fun writeEarlySounds(piece: Open) {
        while (early.isNotEmpty()) {
            val (sound, pts) = early.removeFirst()
            if (pts < piece.startUs || piece.audio < 0) continue
            val info = MediaCodec.BufferInfo().apply { set(0, sound.size, pts, MediaCodec.BUFFER_FLAG_KEY_FRAME) }
            piece.muxer.writeSampleData(piece.audio, ByteBuffer.wrap(sound), info)
            piece.sounds++
            soundEndUs = pts + FRAME_US
        }
    }

    @Synchronized
    fun finish() {
        finished = true
        closeWaiting()
        close(current)
        current = null
    }

    private fun closeWaiting() { while (waiting.isNotEmpty()) close(waiting.removeFirst()) }

    private fun open(startUs: Long): Open {
        if (dir.usableSpace < RESERVE_BYTES + if (keepRoom) writtenBytes else 0) {
            problem(MuxProblem.STORAGE_FULL)
            throw IOException("mémoire pleine")
        }
        if (originUs < 0) {
            originUs = origin.orStartAt(startUs)
            lastSoundUs = maxOf(lastSoundUs, startUs) // le premier son aussi peut tarder
        }
        nextCutUs = originUs + cutAfter(startUs - originUs, pieceUs)
        index++
        val part = File(dir, Names.piece(index) + ".part")
        val muxer = MediaMuxer(part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            muxer.setOrientationHint(rotation)
            val video = muxer.addTrack(videoFormat!!)
            val audio = audioFormat?.let { muxer.addTrack(it) } ?: -1
            muxer.start()
            return Open(muxer, part, startUs, video, audio)
        } catch (e: Exception) {
            release(muxer)
            part.delete()
            throw e
        }
    }

    private fun close(piece: Open?) {
        piece ?: return
        val ok = try {
            fillSilence(piece)
            endLastImage(piece)
            piece.muxer.stop()
            piece.images > 0
        } catch (e: Exception) {
            journal.note("morceaux", "${piece.part.name} illisible (${piece.images} images, ${piece.sounds} sons)", e)
            false
        }
        release(piece.muxer)
        val done = File(piece.part.path.removeSuffix(".part"))
        if (ok && piece.part.renameTo(done)) {
            writtenBytes += done.length()
            onPiece(Piece(done, maxOf(0, piece.startUs - originUs), piece.lastUs - piece.startUs))
        } else {
            piece.part.delete()
            val full = dir.usableSpace < NEARLY_FULL
            if (piece.images > 0) problem(if (full) MuxProblem.STORAGE_FULL else MuxProblem.PIECE_LOST)
        }
    }

    /**
     * Dit combien de temps dure la dernière image : jusqu'au morceau suivant. Sinon Android le devine d'après l'image
     * d'avant, et avec des images irrégulières la vidéo assemblée s'allonge, avec de petits trous dans le son.
     */
    private fun endLastImage(piece: Open) {
        if (piece.images == 0 || piece.nextUs <= piece.lastUs) return
        val end = MediaCodec.BufferInfo().apply { set(0, 0, piece.nextUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM) }
        piece.muxer.writeSampleData(piece.video, ByteBuffer.allocate(0), end)
    }

    private fun release(muxer: MediaMuxer) {
        try {
            muxer.release()
        } catch (e: IllegalStateException) {
            journal.note("morceaux", "fermeture d'un morceau", e)
        }
    }

    /** Une annonce toutes les 20 s au plus : une mémoire pleine échoue à chaque image. */
    private fun problem(p: MuxProblem) {
        val now = System.nanoTime()
        if (toldAtNs != 0L && now - toldAtNs < 20_000_000_000L) return
        toldAtNs = now
        journal.note("morceaux", "$p, ${dir.usableSpace / 1_000_000} Mo libres, ${writtenBytes / 1_000_000} Mo écrits")
        onProblem(p)
    }

    /**
     * Micro coupé ou en retard : Android refuse de terminer un fichier au son vide, et perd l'IMAGE. Le silence
     * commence après le son déjà rangé dans le morceau d'avant : par-dessus, il décalerait toute la suite.
     */
    private fun fillSilence(piece: Open) {
        if (piece.audio < 0 || piece.sounds > 0) return
        val buf = ByteBuffer.wrap(SILENCE)
        val info = MediaCodec.BufferInfo()
        var at = maxOf(piece.startUs, soundEndUs)
        do {
            buf.position(0)
            info.set(0, SILENCE.size, at, MediaCodec.BUFFER_FLAG_KEY_FRAME)
            piece.muxer.writeSampleData(piece.audio, buf, info)
            piece.sounds++
            at += FRAME_US
        } while (at < piece.lastUs)
        soundEndUs = at
    }

    companion object {
        private const val MAX_WAITING = 4
        private const val SOUND_LATE_US = 3_000_000L
        private const val RESERVE_BYTES = 150L * 1024 * 1024
        private const val NEARLY_FULL = 50L * 1024 * 1024

        /** Trame AAC-LC mono muette. */
        private val SILENCE = byteArrayOf(0x01, 0x18, 0x20, 0x07)

        /** Durée d'une trame de son : 1024 échantillons à 48 kHz. */
        private const val FRAME_US = 21_333L

        /** Prochaine coupe : multiples fixes de la durée, sans dérive. 5 % de tolérance pour une image clé avancée. */
        internal fun cutAfter(atUs: Long, pieceUs: Long): Long {
            val tolerance = pieceUs / 20
            return ((atUs + tolerance) / pieceUs + 1) * pieceUs - tolerance
        }
    }
}
