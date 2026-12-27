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
 * rien n'est filmé (essai réel du 27/12/2026). Tout se passe dans un fil à part ; en retard, elle saute des images.
 */
internal class SmallImage(
    private val size: Size, private val target: Surface, private val journal: Journal, private val onDead: () -> Unit,
) : Encoded {
    private sealed interface Step
    private class Begin(val format: MediaFormat) : Step
    private class Image(val data: ByteArray, val ptsUs: Long, val flags: Int) : Step
    private data object End : Step

    private val waiting = LinkedBlockingQueue<Step>()
    /** Une image a été sautée : les suivantes ne se comprennent plus avant la prochaine image clé. */
    @Volatile private var broken = false
    @Volatile private var skipped = 0
    @Volatile private var stopped = false
    private val worker = thread(name = "petite image") {
        try {
            GlCopy(target, size).use { work(it) }
        } catch (e: Exception) { // décodeur repris par Android, dessin impossible : la vraie vidéo continue
            if (!stopped) {
                journal.note("petite image", "perdue", e)
                onDead()
            }
        }
    }

    override fun onFormat(format: MediaFormat) { waiting.add(Begin(format)) }

    override fun onImage(image: ByteBuffer, info: MediaCodec.BufferInfo) {
        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        if (waiting.size >= ROOM || broken && !key) {
            broken = true
            skipped++
            return
        }
        broken = false
        val data = ByteArray(info.size)
        image.duplicate().apply { position(info.offset) }.get(data)
        waiting.add(Image(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME))
    }

    /** Fin normale : les dernières images sont dessinées. */
    fun finish(waitMs: Long) {
        waiting.add(End)
        worker.join(waitMs)
        stopped = true
    }

    fun abandon() {
        stopped = true
        worker.join(500)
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
                is Image -> decoder?.give(step.data, step.ptsUs, step.flags)
                End -> {
                    decoder?.drain()
                    return
                }
            }
        } finally {
            decoder?.close()
        }
    }

    private inner class Decoder(format: MediaFormat, private val gl: GlCopy) {
        private val codec: MediaCodec
        private val info = MediaCodec.BufferInfo()

        init {
            val mime = checkNotNull(format.getString(MediaFormat.KEY_MIME))
            // Seulement de quoi décoder : le reste ne regarde que l'encodeur.
            val wanted = MediaFormat.createVideoFormat(
                mime, format.getInteger(MediaFormat.KEY_WIDTH), format.getInteger(MediaFormat.KEY_HEIGHT),
            )
            for (k in listOf("csd-0", "csd-1")) format.getByteBuffer(k)?.let { wanted.setByteBuffer(k, it) }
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
                val shown = info.size > 0
                gl.expect()
                codec.releaseOutputBuffer(i, shown)
                if (shown && !gl.copy(info.presentationTimeUs)) skipped++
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

    override fun toString() = "$skipped sautées"

    private companion object {
        /** Trois secondes de vidéo, environ 2 Mo : au-delà, le téléphone ne suit pas. */
        const val ROOM = 90
    }
}
