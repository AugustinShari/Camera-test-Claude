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
    /** Si non nul : la prise ENTIÈRE est aussi écrite dans ce fichier unique (finalisé à l'arrêt). */
    private val wholeFile: File? = null,
    private val onClosed: (File, Long) -> Unit,
) {
    private class Seg(val muxer: MediaMuxer, val part: File, val startUs: Long, val v: Int, val a: Int) {
        var samples = 0
        var lastUs = startUs
    }
    private var whole: Seg? = null
    /** Une seule erreur d'écriture suffit à abandonner le fichier complet : un fichier tronqué ne doit jamais être publié. */
    private var wholeFailed = false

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
        seg.lastUs = maxOf(seg.lastUs, info.presentationTimeUs)
        whole?.let { w -> runCatching { w.muxer.writeSampleData(w.v, buf, info); w.samples++; w.lastUs = info.presentationTimeUs }.onFailure { abandonWhole() } }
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
        whole?.let { w -> if (w.a >= 0 && info.presentationTimeUs >= w.startUs) runCatching { w.muxer.writeSampleData(w.a, buf, info) }.onFailure { abandonWhole() } }
    }

    @Synchronized
    fun finish() {
        closeSeg(previous); previous = null
        closeSeg(current); current = null
        whole?.let { w ->
            // Le fichier complet garde son nom provisoire : le service le vérifie, le hache, le chiffre puis le publie.
            val ok = !wholeFailed && w.samples > 0 && runCatching { w.muxer.stop() }.isSuccess
            runCatching { w.muxer.release() }
            if (!ok) w.part.delete()
        }
        whole = null
    }

    private fun abandonWhole() {
        val w = whole ?: return
        wholeFailed = true
        whole = null
        runCatching { w.muxer.release() }
        w.part.delete()
    }

    private fun open(startUs: Long): Seg {
        val wf = wholeFile
        if (index == 0 && wf != null) whole = runCatching { openAt(wf, startUs) }.getOrNull()
        // Espace disque : le fichier complet double l'occupation locale ; sous 600 Mo libres on l'abandonne, les morceaux font foi.
        if (whole != null && dir.usableSpace < 600L * 1024 * 1024) abandonWhole()
        index++
        return openAt(File(dir, "seg_%06d.mp4.part".format(index)), startUs)
    }

    private fun openAt(part: File, startUs: Long): Seg {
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
            if (s.part.renameTo(done)) onClosed(done, s.lastUs - s.startUs)
        } else s.part.delete()
    }
}
