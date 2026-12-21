package org.temoin

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Découpe le flux encodé en fichiers MP4 autonomes de quelques secondes, sans trou :
 * chaque segment commence sur une image clé, et le segment précédent reste ouvert
 * le temps de recevoir le son qui lui appartient. Un segment n'apparaît sous son nom
 * final (.mp4) qu'une fois complet : un téléphone arraché ne laisse donc jamais de
 * fichier corrompu dans la file d'envoi, au pire un .part non envoyé.
 */
class SegmentMuxer(
    private val dir: File,
    private val segmentUs: Long,
    private val orientation: Int,
    private val expectAudio: Boolean,
    private val onClosed: (File) -> Unit,
) {
    private class Seg(val muxer: MediaMuxer, val part: File, val startUs: Long, val v: Int, val a: Int) {
        var samples = 0
    }

    private var videoFormat: MediaFormat? = null
    private var audioFormat: MediaFormat? = null
    private var current: Seg? = null
    private var previous: Seg? = null
    private var index = 0

    @Synchronized fun setVideoFormat(f: MediaFormat) { videoFormat = f }
    @Synchronized fun setAudioFormat(f: MediaFormat) { audioFormat = f }

    @Synchronized
    fun writeVideo(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        val cur = current
        if (cur == null) {
            if (!key || videoFormat == null || (expectAudio && audioFormat == null)) return
            current = open(info.presentationTimeUs)
        } else if (key && info.presentationTimeUs - cur.startUs >= segmentUs * 95 / 100) {
            closeSeg(previous)
            previous = cur
            current = open(info.presentationTimeUs)
        }
        val seg = current ?: return
        seg.muxer.writeSampleData(seg.v, buf, info)
        seg.samples++
        // Si le son n'arrive plus, ne pas garder l'ancien segment ouvert indéfiniment.
        previous?.let { if (info.presentationTimeUs - seg.startUs > 500_000) { closeSeg(it); previous = null } }
    }

    @Synchronized
    fun writeAudio(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        val cur = current ?: return
        val prev = previous
        val target = when {
            info.presentationTimeUs >= cur.startUs -> {
                if (prev != null) { closeSeg(prev); previous = null }
                cur
            }
            prev != null && info.presentationTimeUs >= prev.startUs -> prev
            else -> return
        }
        if (target.a >= 0) { target.muxer.writeSampleData(target.a, buf, info); target.samples++ }
    }

    @Synchronized
    fun finish() {
        closeSeg(previous); previous = null
        closeSeg(current); current = null
    }

    private fun open(startUs: Long): Seg {
        index++
        val part = File(dir, "seg_%06d.mp4.part".format(index))
        val m = MediaMuxer(part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        m.setOrientationHint(orientation)
        val v = m.addTrack(videoFormat!!)
        val a = audioFormat?.let { m.addTrack(it) } ?: -1
        m.start()
        return Seg(m, part, startUs, v, a)
    }

    private fun closeSeg(s: Seg?) {
        s ?: return
        val ok = runCatching { if (s.samples > 0) s.muxer.stop() }.isSuccess && s.samples > 0
        runCatching { s.muxer.release() }
        if (ok) {
            val done = File(s.part.path.removeSuffix(".part"))
            if (s.part.renameTo(done)) onClosed(done)
        } else s.part.delete()
    }
}
