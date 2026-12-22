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
 *
 * En plus, la prise entière est écrite dans un fichier unique ([wholeFile]). Si la caméra change
 * en cours de prise (avant ↔ arrière), l'orientation change : un nouveau segment et une nouvelle
 * « partie » du fichier complet commencent à la première image clé de la nouvelle caméra.
 */
class SegmentMuxer(
    private val dir: File,
    private val segmentUs: Long,
    private var orientation: Int,
    private var expectAudio: Boolean,
    /** Si non nul : la prise ENTIÈRE est aussi écrite dans ce fichier unique (finalisé à l'arrêt). */
    private val wholeFile: File? = null,
    /** Place à laisser libre : sous ce seuil, plus aucun morceau n'est ouvert (la version légère, plus sobre, continue plus longtemps). */
    private val reserveBytes: Long = 0,
    /** Des images filmées n'ont pas pu être enregistrées (mémoire pleine, fichier illisible) : l'utilisateur doit le savoir. */
    private val onProblem: (String) -> Unit = {},
    /** Morceau terminé : fichier, position dans la prise (µs depuis la première image), durée (µs). */
    private val onClosed: (File, Long, Long) -> Unit,
) {
    /** Heure de la première image de la prise : origine des positions, pour recoller les morceaux au plus juste. */
    private var originUs = -1L
    /** Prochaine coupe : multiples fixes de la durée choisie, pour que la HD et la version légère se coupent aux mêmes instants, sans dérive. */
    private var nextCutUs = 0L
    private class Seg(val muxer: MediaMuxer, val part: File, val startUs: Long, val v: Int, val a: Int) {
        var samples = 0
        var sounds = 0
        var lastUs = startUs
    }

    private var videoFormat: MediaFormat? = null
    private var audioFormat: MediaFormat? = null
    private var current: Seg? = null
    /** Morceaux coupés qui attendent la fin de leur son, du plus ancien au plus récent : sur un téléphone chargé, il arrive jusqu'à 3 s après l'image. */
    private val waiting = ArrayDeque<Seg>()
    private fun closeWaiting() { while (waiting.isNotEmpty()) closeSeg(waiting.removeFirst()) }
    private var index = 0
    private var whole: Seg? = null
    private var wholeIndex = 0
    private val wholeDone = ArrayList<File>()
    /** Une seule erreur d'écriture suffit à abandonner le fichier complet : un fichier tronqué ne doit jamais être publié. */
    private var wholeFailed = false
    private var pendingOrientation: Int? = null
    private var switchAfterUs = Long.MAX_VALUE

    /** Micro indisponible : ne plus attendre le son pour ouvrir les morceaux (sinon aucune vidéo ne serait écrite). */
    @Synchronized fun disableAudio() { expectAudio = false }
    private var firstKeyWithoutAudioUs = -1L

    @Synchronized fun setVideoFormat(f: MediaFormat) { videoFormat = f }

    /**
     * L'encodeur a été perdu et va être remplacé : ce qui est filmé est fermé tout de suite (donc envoyé), et la suite commence par un
     * nouveau morceau et une nouvelle partie du fichier complet, car le nouvel encodeur peut avoir d'autres paramètres.
     */
    @Synchronized fun encoderLost() {
        closeWaiting()
        closeSeg(current); current = null
        if (whole != null) { closeWhole(); reopenWhole = true }
        videoFormat = null
    }
    private var reopenWhole = false
    @Synchronized fun setAudioFormat(f: MediaFormat) { audioFormat = f }

    /** Nouvelle orientation, appliquée à la première image clé postérieure à [afterUs]. */
    @Synchronized fun changeOrientation(newOrientation: Int, afterUs: Long) {
        if (newOrientation == orientation && pendingOrientation == null) return
        pendingOrientation = newOrientation; switchAfterUs = afterUs
    }

    /** Après [finish], une image en retard ne doit pas ouvrir un nouveau morceau que personne ne fermerait. */
    private var finished = false

    @Synchronized
    fun writeVideo(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (finished) return
        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        val pts = info.presentationTimeUs
        val switching = pendingOrientation != null && key && pts >= switchAfterUs
        val cur = current
        if (cur == null) {
            if (!key || videoFormat == null) return
            if (expectAudio && audioFormat == null) {
                // Le son n'arrive pas : au-delà de 2 s, on filme sans son plutôt que de ne rien enregistrer.
                if (firstKeyWithoutAudioUs < 0) firstKeyWithoutAudioUs = pts
                if (pts - firstKeyWithoutAudioUs < 2_000_000) return
                expectAudio = false
            }
            val turned = pendingOrientation?.let { orientation = it; pendingOrientation = null; switchAfterUs = Long.MAX_VALUE; it } != null
            if (turned && whole != null) { closeWhole(); reopenWhole = true } // caméra changée pendant une interruption : l'autre orientation va dans une autre partie
            current = open(pts)
            if (reopenWhole) { reopenWhole = false; openWhole(pts) }
        } else if (switching || (key && pts >= nextCutUs)) {
            waiting += cur
            while (waiting.size > MAX_WAITING) closeSeg(waiting.removeFirst())
            current = null // si l'ouverture échoue (mémoire pleine), le morceau terminé ne doit pas rester aussi « en cours »
            if (switching) {
                orientation = pendingOrientation!!; pendingOrientation = null; switchAfterUs = Long.MAX_VALUE
                closeWhole()
                openWhole(pts)
            }
            try { current = open(pts) } catch (e: Exception) { closeWaiting(); throw e }
        } else if (pendingOrientation != null && pts >= switchAfterUs) {
            return // images de la nouvelle caméra avant sa première image clé : écartées (rotation encore inconnue)
        }
        val seg = current ?: return
        seg.muxer.writeSampleData(seg.v, buf, info)
        seg.samples++
        seg.lastUs = maxOf(seg.lastUs, pts)
        whole?.let { w -> runCatching { w.muxer.writeSampleData(w.v, buf, info); w.samples++; w.lastUs = pts }.onFailure { abandonWhole() } }
        if (pts - lastSoundUs > 3_000_000) closeWaiting() // le son ne vient plus : ne pas attendre
    }

    /** Vrai quand le morceau en cours a atteint sa durée : il ne manque plus qu'une image clé pour couper. */
    @Synchronized
    fun cutDue(ptsUs: Long) = !finished && current != null && (ptsUs >= nextCutUs || pendingOrientation != null && ptsUs >= switchAfterUs)

    private var lastSoundUs = Long.MIN_VALUE / 2

    @Synchronized
    fun writeAudio(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        lastSoundUs = info.presentationTimeUs
        val cur = current ?: return
        // Plus d'images depuis longtemps (caméra perdue) : fermer ce qui est déjà filmé pour qu'il soit envoyé,
        // au lieu d'accumuler le son dans un morceau qui ne serait jamais fermé.
        if (info.presentationTimeUs - cur.lastUs > segmentUs * 3) {
            closeWaiting()
            closeSeg(cur); current = null
            return
        }
        // Le morceau auquel ce son appartient ; ceux d'avant ont tout le leur.
        while (waiting.isNotEmpty() && info.presentationTimeUs >= (waiting.getOrNull(1) ?: cur).startUs) closeSeg(waiting.removeFirst())
        val target = waiting.firstOrNull() ?: cur
        if (info.presentationTimeUs < target.startUs) return
        if (target.a >= 0) { target.muxer.writeSampleData(target.a, buf, info); target.samples++; target.sounds++ }
        whole?.let { w -> if (w.a >= 0 && info.presentationTimeUs >= w.startUs) runCatching { w.muxer.writeSampleData(w.a, buf, info); w.sounds++ }.onFailure { abandonWhole() } }
    }

    /** Ferme tout ; renvoie les parties du fichier complet, valides et dans l'ordre (vide si une erreur est survenue). */
    @Synchronized
    fun finish(): List<File> {
        finished = true
        closeWaiting()
        closeSeg(current); current = null
        closeWhole()
        if (wholeFailed) { wholeDone.forEach { it.delete() }; wholeDone.clear() }
        return wholeDone.toList()
    }

    private fun openWhole(startUs: Long) {
        val wf = wholeFile ?: return
        if (wholeFailed) return
        wholeIndex++
        val f = if (wholeIndex == 1) wf else File(wf.parentFile, wf.name.removeSuffix(".part") + "-$wholeIndex.part")
        whole = runCatching { openAt(f, startUs) }.getOrElse { wholeFailed = true; null }
    }

    private fun closeWhole() {
        val w = whole ?: return
        whole = null
        val ok = !wholeFailed && w.samples > 0 && runCatching { fillSilence(w, w.startUs); w.muxer.stop() }.isSuccess
        runCatching { w.muxer.release() }
        if (ok) wholeDone += w.part else { w.part.delete(); if (w.samples > 0) wholeFailed = true }
    }

    private fun abandonWhole() {
        val w = whole ?: return
        wholeFailed = true
        whole = null
        runCatching { w.muxer.release() }
        w.part.delete()
    }

    private fun open(startUs: Long): Seg {
        if (originUs < 0) originUs = startUs
        if (dir.usableSpace < reserveBytes) { problem("Téléphone plein : la suite n'est plus enregistrée. Libérez de la place."); throw java.io.IOException("mémoire pleine") }
        nextCutUs = originUs + cutAfter(startUs - originUs, segmentUs)
        if (index == 0) { openWhole(startUs); lastSoundUs = maxOf(lastSoundUs, startUs) } // le premier son aussi peut tarder
        // Espace disque : le fichier complet double l'occupation locale ; sous 600 Mo libres on l'abandonne, les morceaux font foi.
        if (whole != null && dir.usableSpace < 600L * 1024 * 1024) abandonWhole()
        index++
        return openAt(File(dir, "${pieceName(index)}.part"), startUs)
    }

    private var toldAt = 0L
    private fun problem(text: String) { val now = System.nanoTime() / 1_000_000_000 + 1; if (toldAt == 0L || now - toldAt > 20) { toldAt = now; onProblem(text) } }

    private fun openAt(part: File, startUs: Long): Seg {
        val m = try { MediaMuxer(part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) } catch (e: Exception) { part.delete(); throw e }
        try {
            m.setOrientationHint(orientation)
            val v = m.addTrack(videoFormat!!)
            val a = audioFormat?.let { m.addTrack(it) } ?: -1
            m.start()
            return Seg(m, part, startUs, v, a)
        } catch (e: Exception) { runCatching { m.release() }; part.delete(); throw e }
    }

    companion object {
        private const val MAX_WAITING = 4
        /** Toujours en chiffres 0-9, même sur un téléphone réglé en arabe ou en persan : l'ordinateur refuserait tout autre nom. */
        fun pieceName(n: Int): String = "seg_%06d.mp4".format(java.util.Locale.ROOT, n)

        /** Instant de coupe suivant pour un morceau commençant à [at] (5 % de tolérance : une image clé un peu en avance suffit). */
        internal fun cutAfter(at: Long, segmentUs: Long): Long { val tol = segmentUs / 20; return ((at + tol) / segmentUs + 1) * segmentUs - tol }

        /** Trame AAC-LC mono muette (1024 échantillons, soit 21,3 ms à 48 kHz). */
        private val SILENCE = byteArrayOf(0x01, 0x18, 0x20, 0x07)
        private const val SILENCE_US = 21_333L
    }

    /**
     * Micro coupé ou en retard : la piste du son est restée vide, et Android refuse alors de terminer le fichier, donc perd l'IMAGE.
     * On y met du silence jusqu'à [untilUs].
     */
    private fun fillSilence(s: Seg, untilUs: Long) {
        if (s.a < 0 || s.sounds > 0) return
        val buf = ByteBuffer.wrap(SILENCE); val info = MediaCodec.BufferInfo(); var t = s.startUs
        do { buf.position(0); info.set(0, SILENCE.size, t, MediaCodec.BUFFER_FLAG_KEY_FRAME); s.muxer.writeSampleData(s.a, buf, info); s.sounds++; t += SILENCE_US } while (t < untilUs)
    }

    private fun closeSeg(s: Seg?) {
        s ?: return
        val ok = runCatching { if (s.samples > 0) { fillSilence(s, s.lastUs); s.muxer.stop() } }.onFailure { android.util.Log.w("Temoin", "morceau ${s.part.name} illisible", it) }.isSuccess && s.samples > 0
        runCatching { s.muxer.release() }
        if (ok) {
            val done = File(s.part.path.removeSuffix(".part"))
            if (s.part.renameTo(done)) onClosed(done, s.startUs - originUs, s.lastUs - s.startUs)
        } else {
            s.part.delete()
            if (s.samples > 0) problem(if (dir.usableSpace < 50L * 1024 * 1024) "Téléphone plein : la suite n'est plus enregistrée. Libérez de la place." else "Un morceau de vidéo n'a pas pu être enregistré.")
        }
    }
}
