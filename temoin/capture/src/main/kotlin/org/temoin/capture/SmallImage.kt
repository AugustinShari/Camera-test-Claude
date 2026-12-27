package org.temoin.capture

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Size
import android.view.Surface
import org.temoin.contrat.Journal
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Reçoit la vidéo au fur et à mesure qu'elle est encodée. Ne doit jamais faire attendre l'encodeur. */
internal interface Encoded {
    /** Un encodeur commence, le premier ou un neuf. */
    fun onFormat(format: MediaFormat)
    fun onImage(image: ByteBuffer, info: MediaCodec.BufferInfo)
}

/**
 * Tire la petite image de la vidéo déjà encodée : décodée, réduite, puis dessinée sur [target], l'entrée de l'encodeur
 * léger. La caméra n'en sait rien : le S25 Ultra accepte de donner une troisième image, puis n'en donne plus aucune et
 * rien n'est filmé (essai réel du 27/12/2026). Tout se passe dans un fil à part. En retard, elle dessine une image sur
 * deux, puis sur trois ; trop en retard, elle s'arrête, car la liste des morceaux ne montrerait pas un vrai trou.
 */
internal class SmallImage(
    private val size: Size, private val target: Surface, private val journal: Journal, private val onDead: () -> Unit,
) : Encoded {
    private sealed interface Step
    private class Begin(val format: MediaFormat) : Step
    private class Image(val data: ByteArray, val ptsUs: Long, val flags: Int) : Step
    private data object End : Step

    private val waiting = LinkedBlockingQueue<Step>()
    /** Réglages du flux en cours : deux fois les mêmes, le décodeur continue. */
    private var settings: List<List<Byte>?> = emptyList()
    /** Un nouveau flux ne se comprend qu'à partir d'une image clé. */
    @Volatile private var lost = true
    @Volatile private var stopped = false
    @Volatile private var latest = 0
    private var images = 0
    private var drawn = 0
    private var busyNs = 0L
    private val worker = thread(name = "petite image") {
        try {
            GlCopy(target, size).use { work(it) }
        } catch (e: Throwable) { // décodeur repris par Android, plus de mémoire : la vraie vidéo continue
            fail("perdue", e)
        }
    }

    @Synchronized
    private fun fail(why: String, error: Throwable? = null) {
        if (stopped) return
        stopped = true
        journal.note("petite image", why, error)
        onDead()
    }

    override fun onFormat(format: MediaFormat) {
        val now = CSD.map { k -> format.getByteBuffer(k)?.duplicate()?.let { b -> List(b.remaining()) { b.get() } } }
        if (now == settings) return
        settings = now
        lost = true
        waiting.add(Begin(format))
    }

    override fun onImage(image: ByteBuffer, info: MediaCodec.BufferInfo) {
        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        if (stopped || lost && !key) return
        if (waiting.size >= ROOM) return fail("trop en retard")
        lost = false
        latest = maxOf(latest, waiting.size)
        val data = ByteArray(info.size)
        image.duplicate().apply { position(info.offset) }.get(data)
        waiting.add(Image(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME))
    }

    /** Fin normale : les dernières images sont dessinées. Faux si l'on n'a pas pu les attendre. */
    fun finish(waitMs: Long): Boolean {
        waiting.add(End)
        worker.join(waitMs)
        stopped = true
        return !worker.isAlive
    }

    /**
     * S'arrête, puis fait [then] une fois le dernier dessin fini, même plus tard. L'encodeur léger se ferme là, et
     * jamais avant : cause supposée d'un plantage sur un téléphone virtuel saturé (27/12/2026).
     */
    fun abandon(then: () -> Unit) {
        stopped = true
        worker.join(1_000)
        if (!worker.isAlive) return then()
        journal.note("petite image", "dessine encore : son encodeur sera fermé après elle")
        thread(isDaemon = true, name = "fermeture après dessin") {
            worker.join()
            then()
        }
    }

    private fun work(gl: GlCopy) {
        var decoder: Decoder? = null
        try {
            while (!stopped) when (val step = waiting.poll(10, TimeUnit.MILLISECONDS)) {
                null -> decoder?.draw(0)
                is Begin -> {
                    decoder?.drain()
                    decoder?.close()
                    decoder = null // l'ancien est fermé, même si le neuf est refusé
                    decoder = Decoder(step.format, gl)
                }
                is Image -> {
                    val start = System.nanoTime()
                    decoder?.give(step.data, step.ptsUs, step.flags)
                    busyNs += System.nanoTime() - start
                    images++
                }
                End -> {
                    decoder?.drain()
                    return
                }
            }
        } finally {
            decoder?.close()
            val eachMs = busyNs / 1_000_000 / maxOf(1, images)
            journal.note("petite image", "$images images décodées, $drawn dessinées, $eachMs ms chacune ; " +
                "dessin : ${gl.pace(drawn)} ; retard : $latest images au plus")
        }
    }

    private inner class Decoder(format: MediaFormat, private val gl: GlCopy) {
        private val codec: MediaCodec
        private val info = MediaCodec.BufferInfo()
        private var turn = 0

        init {
            val mime = checkNotNull(format.getString(MediaFormat.KEY_MIME))
            // Seulement de quoi décoder : le reste ne regarde que l'encodeur.
            val wanted = MediaFormat.createVideoFormat(
                mime, format.getInteger(MediaFormat.KEY_WIDTH), format.getInteger(MediaFormat.KEY_HEIGHT),
            )
            for (k in CSD) format.getByteBuffer(k)?.let { wanted.setByteBuffer(k, it) }
            wanted.setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            wanted.setInteger(MediaFormat.KEY_PRIORITY, 1) // après la vraie vidéo, si la puce doit choisir
            codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(wanted, gl.input, null, 0)
                codec.start()
            } catch (e: Exception) {
                codec.release()
                throw e
            }
            journal.note("décodeur", "${codec.name}, $mime")
        }

        fun give(data: ByteArray, ptsUs: Long, flags: Int) {
            while (!stopped) {
                val i = codec.dequeueInputBuffer(5_000)
                if (i >= 0) {
                    checkNotNull(codec.getInputBuffer(i)).put(data)
                    codec.queueInputBuffer(i, 0, data.size, ptsUs, flags)
                    draw(0)
                    return
                }
                draw(0)
            }
        }

        /** Dessine tout ce qui est prêt. Vrai quand la dernière image est passée. */
        fun draw(waitUs: Long): Boolean {
            while (true) {
                val i = codec.dequeueOutputBuffer(info, waitUs)
                if (i == MediaCodec.INFO_TRY_AGAIN_LATER) return false
                if (i < 0) continue // le format de sortie n'apprend rien : l'image est dessinée telle quelle
                val shown = info.size > 0 && turn++ % (1 + waiting.size / LATE) == 0
                gl.expect()
                codec.releaseOutputBuffer(i, shown)
                if (shown) {
                    gl.copy(info.presentationTimeUs)
                    drawn++
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
            }
        }

        fun drain() {
            give(ByteArray(0), 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            while (!stopped && !draw(10_000)) Unit
        }

        fun close() = try {
            codec.stop()
        } catch (e: IllegalStateException) {
            journal.note("décodeur", "déjà perdu", e)
        } finally {
            codec.release()
        }
    }

    private companion object {
        /** Cinq secondes de vidéo, environ 4 Mo : au-delà, le téléphone ne suit pas. */
        const val ROOM = 150
        /** Une seconde de retard : une image dessinée de moins sur deux, puis davantage. */
        const val LATE = 30
        val CSD = listOf("csd-0", "csd-1")
    }
}
