package org.temoin.capture

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.util.Size
import android.view.Surface
import org.temoin.contrat.Journal
import org.temoin.media.SegmentMuxer
import kotlin.concurrent.thread

/** Un encodeur vidéo et le fil qui le vide. S'il est perdu, on en crée un autre avec le même [muxer]. */
internal class VideoEncoder(
    size: Size,
    private val muxer: SegmentMuxer,
    /** Null : les images arrivent déjà à l'heure du son. */
    private val clock: CameraClock?,
    private val frames: FrameCount,
    private val journal: Journal,
    /** Une image est vraiment enregistrée. */
    private val onImage: () -> Unit,
    /** L'encodeur s'est arrêté sans qu'on le lui demande. */
    private val onDead: (VideoEncoder) -> Unit,
    /** Copie légère : petite image en H.264, que tous les téléphones savent faire en plus de la première. */
    light: Boolean = false,
    /** Qui d'autre veut la vidéo encodée, à cet instant. */
    private val also: () -> Encoded? = { null },
) {
    private val codec: MediaCodec
    val surface: Surface
    /** Heure de la dernière image sortie, ou de la création de l'encodeur. */
    @Volatile var lastImageNs = System.nanoTime()
        private set
    @Volatile private var ending = false
    @Volatile private var closed = false
    private val drainer: Thread

    init {
        val mime = if (light) MediaFormat.MIMETYPE_VIDEO_AVC else mime()
        // Environ 6 ou 10 Mbit/s en 1080p, 0,7 pour la copie légère.
        val bitsPerPixel = if (light || mime == MediaFormat.MIMETYPE_VIDEO_HEVC) 3 else 5
        val format = MediaFormat.createVideoFormat(mime, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitsPerPixel * size.width * size.height)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) // une image clé par seconde : coupes précises
        }
        codec = MediaCodec.createEncoderByType(mime)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw e
        }
        journal.note("encodeur", "${codec.name}, $mime, $size")
        drainer = thread(name = "images") {
            try {
                drain()
            } catch (e: Exception) { // l'encodeur peut être repris par Android à tout instant
                if (!ending) journal.note("encodeur", "perdu", e)
            }
            if (!ending) onDead(this)
        }
    }

    fun requestKeyFrame() {
        try {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (e: IllegalStateException) {
            journal.note("encodeur", "image clé refusée", e)
        }
    }

    /** Fin normale : les dernières images sont écrites avant de fermer. */
    fun finish(waitMs: Long) {
        ending = true
        bounded(journal, "fin de l'image") { codec.signalEndOfInputStream() }
        drainer.join(waitMs)
        release()
    }

    /** Encodeur perdu ou bloqué : rien à en attendre. */
    fun abandon() {
        ending = true
        release()
    }

    /** L'image en cours finit de s'écrire avant la fermeture : elle se lit dans la mémoire même de l'encodeur. */
    private fun release() {
        closed = true
        afterEnd(drainer, journal, "l'encodeur vidéo") {
            bounded(journal, "encodeur vidéo") {
                try {
                    codec.stop()
                } finally {
                    codec.release()
                    surface.release()
                }
            }
        }
    }

    private fun drain() {
        val info = MediaCodec.BufferInfo()
        var askedUs = 0L
        var idle = 0
        while (!closed) {
            val i = codec.dequeueOutputBuffer(info, 10_000)
            idle = if (i >= 0 || !ending) 0 else idle + 1
            if (idle > 100) return // à l'arrêt, plus rien depuis 1 s : tout est écrit
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                muxer.setVideoFormat(codec.outputFormat)
                share { it.onFormat(codec.outputFormat) }
            }
            if (i < 0) continue
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                write(i, info)
                // Des encodeurs ignorent la cadence d'images clés (vu sur Android 11) : sans demande, pas de coupe.
                if (info.presentationTimeUs - askedUs > 300_000 && muxer.cutDue(info.presentationTimeUs)) {
                    askedUs = info.presentationTimeUs
                    requestKeyFrame()
                }
            }
            codec.releaseOutputBuffer(i, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    private fun write(i: Int, info: MediaCodec.BufferInfo) {
        val buf = codec.getOutputBuffer(i) ?: return
        lastImageNs = System.nanoTime()
        clock?.let { info.presentationTimeUs = it.onSoundClock(info.presentationTimeUs) }
        val gap = frames.add(info.presentationTimeUs)
        if (gap > 0) journal.note("images", "trou de ${gap / 1000} ms")
        buf.position(info.offset)
        buf.limit(info.offset + info.size)
        try {
            muxer.writeVideo(buf, info)
            onImage()
        } catch (e: Exception) { // mémoire pleine, fichier refusé : l'image suivante a sa chance
            if (frames.images % 30 == 1L) journal.note("images", "écriture refusée", e)
        }
        share { it.onImage(buf, info) }
    }

    /** Après la vraie vidéo, et sans jamais pouvoir l'arrêter, même à court de mémoire. */
    private fun share(give: (Encoded) -> Unit) {
        try {
            also()?.let(give)
        } catch (e: Throwable) {
            journal.note("copie légère", "image refusée", e)
        }
    }

    companion object {
        /** HEVC s'il est fait par une puce, H.264 sinon. */
        fun mime(): String {
            val hevc = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
                c.isEncoder && c.isHardwareAccelerated &&
                    c.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) }
            }
            return if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        }
    }
}
