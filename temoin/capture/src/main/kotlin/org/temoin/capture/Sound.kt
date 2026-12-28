package org.temoin.capture

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Process
import org.temoin.contrat.Journal
import org.temoin.media.SegmentMuxer
import org.temoin.media.SoundClock
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Micro → AAC → morceaux. Trois précautions vont ensemble : blocs de 100 ms, une seconde de réserve dans le micro, et
 * l'écriture des fichiers dans un fil à part. Une panne du son n'arrête jamais la prise : l'image compte plus.
 */
@SuppressLint("MissingPermission") // vérifiée par l'appelant
internal class Sound(
    /** La vidéo, et sa copie légère s'il y en a une : le même son pour les deux. */
    private val muxers: List<SegmentMuxer>,
    private val journal: Journal,
    private val onTrouble: (Boolean) -> Unit,
) {
    /** Demandé au service du son, qui peut ne jamais répondre : d'abord dans [microphone], qui ne l'attend pas. */
    private val minBytes by lazy {
        AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    }
    private val block get() = maxOf(minBytes, RATE * 2 / 10)
    @Volatile private var running = false
    @Volatile private var mic: AudioRecord? = null
    @Volatile private var lastSoundUs = 0L

    /** Depuis quand le micro écoute : son premier bloc commence là, pas quand on le lit. */
    @Volatile private var listeningUs = 0L
    private var clock = SoundClock(RATE, 0, 0)
    private var refused = 0
    private var feeder: Thread? = null

    /** Faux si le micro ou l'encodeur du son est indisponible : la prise se fait alors sans son. */
    fun start(): Boolean {
        val m = opened(journal, "micro", OPEN_MS, ::release) { microphone() } ?: return false
        val first = opened(journal, "encodeur du son", OPEN_MS, MediaCodec::release) { encoder() }
        if (first == null) {
            bounded(journal, "micro") { release(m) }
            return false
        }
        mic = m
        running = true
        lastSoundUs = CameraClock.nowUs()
        feeder = thread(name = "son") { run(first) }
        return true
    }

    /** Vrai si le micro n'a rien donné depuis longtemps. */
    fun silent() = running && CameraClock.nowUs() - lastSoundUs > MUTE_US

    /** Appel en cours, ou autre application prioritaire : Android donne alors du silence à la place du son. */
    @Volatile var muted = false
        private set

    /** Ce qui surveille chaque micro ouvert. À rendre avec lui : Android garderait sinon toute la prise en mémoire. */
    private val ears = ConcurrentHashMap<AudioRecord, AudioManager.AudioRecordingCallback>()

    private fun listenForMute(m: AudioRecord) {
        val ear = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                muted = configs.any { it.clientAudioSessionId == m.audioSessionId && it.isClientSilenced }
            }
        }
        ears[m] = ear
        m.registerAudioRecordingCallback(Runnable::run, ear)
    }

    private fun release(m: AudioRecord) {
        try {
            ears.remove(m)?.let(m::unregisterAudioRecordingCallback)
        } finally {
            m.release()
        }
    }

    /** Plus de nouveau son. À appeler quand l'image s'arrête : [stop] attend ensuite la fin de l'écriture. */
    fun end() { running = false }

    fun stop(waitMs: Long) {
        end()
        val m = mic
        bounded(journal, "arrêt du micro") { m?.stop() } // peut ne jamais revenir
        feeder?.join(waitMs)
        bounded(journal, "micro") { m?.let(::release) }
        if (mic !== m) bounded(journal, "second micro") { mic?.let(::release) }
        mic = null
    }

    override fun toString() = "$clock, $refused blocs refusés par l'encodeur"

    private fun microphone(): AudioRecord? {
        for (bytes in listOf(maxOf(minBytes * 4, RATE * 2), minBytes * 4)) {
            var r: AudioRecord? = null
            try {
                r = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bytes)
                if (r.state == AudioRecord.STATE_INITIALIZED) {
                    listenForMute(r)
                    r.startRecording()
                    listeningUs = CameraClock.nowUs()
                    return r
                }
                journal.note("son", "micro refusé, réserve de $bytes octets")
            } catch (e: Exception) {
                journal.note("son", "micro refusé", e)
            }
            r?.let(::release)
        }
        return null
    }

    private fun encoder(): MediaCodec {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(minBytes * 4, block))
        }
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            return c
        } catch (e: Exception) {
            c.release()
            throw e
        }
    }

    private fun newClock(startUs: Long): SoundClock {
        val reserve = maxOf(mic?.bufferSizeInFrames ?: 0, minBytes * 2)
        return SoundClock(RATE, reserve * 1_000_000L / RATE, startUs)
    }

    /** Un encodeur perdu est remplacé tant que la prise dure. */
    private fun run(first: MediaCodec) {
        urgent()
        val writer = Executors.newSingleThreadExecutor { job ->
            Thread({ urgent(); job.run() }, "écriture-son").apply { isDaemon = true }
        }
        var next: MediaCodec? = first
        while (next != null) {
            val codec: MediaCodec = next
            val drainer = thread(name = "vidage-son") { urgent(); drain(codec, writer) }
            try {
                feed(codec)
            } catch (e: Exception) {
                journal.note("son", "interrompu", e)
                if (running) onTrouble(true)
            }
            afterEnd(drainer, journal, "l'encodeur du son", LAST_SOUND_MS) {
                bounded(journal, "encodeur du son") { try { codec.stop() } finally { codec.release() } }
            }
            next = if (running) replacement() else null
        }
        writer.shutdown() // l'arrêt attend ce fil avant de fermer les fichiers
        writer.awaitTermination(LAST_SOUND_MS, TimeUnit.MILLISECONDS)
    }

    private fun replacement(): MediaCodec? {
        while (running) {
            Thread.sleep(1_000)
            try {
                return encoder().also { onTrouble(false) }
            } catch (e: Exception) {
                journal.note("son", "encodeur toujours refusé", e)
            }
        }
        return null
    }

    private fun feed(codec: MediaCodec) {
        // Même micro qu'un encodeur perdu : la suite commence maintenant, pas au début de la prise.
        clock = newClock(if (clock.receivedUs == 0L) listeningUs else CameraClock.nowUs())
        val data = ByteArray(block)
        while (running) {
            val asked = CameraClock.nowUs()
            val n = mic?.read(data, 0, data.size) ?: -1
            if (n > 0) {
                if (silent()) onTrouble(false)
                lastSoundUs = CameraClock.nowUs()
                // Le micro garde plus d'une demi-seconde : mieux vaut attendre un encodeur chargé que perdre un mot.
                give(codec, data, n, lastSoundUs - asked, 500_000)
            } else if (running) reopenMicrophone(n)
        }
        // Le micro garde encore les derniers instants en réserve : ils comptent aussi.
        val limit = CameraClock.nowUs() + 2_000_000
        while (CameraClock.nowUs() < limit) {
            val n = mic?.read(data, 0, data.size, AudioRecord.READ_NON_BLOCKING) ?: 0
            if (n <= 0) break
            give(codec, data, n, 0, 200_000)
        }
        val i = codec.dequeueInputBuffer(50_000)
        if (i >= 0) codec.queueInputBuffer(i, 0, 0, clock.endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
    }

    /** Micro repris par le système : en rouvrir un, à l'heure juste. L'image, elle, continue. */
    private fun reopenMicrophone(code: Int) {
        journal.note("son", "micro perdu (code $code), réouverture")
        mic?.let(::release)
        mic = null
        muted = false
        Thread.sleep(500)
        if (running) mic = microphone()
        if (!running) { // arrêtée pendant l'ouverture : plus personne ne le refermerait
            mic?.let(::release)
            mic = null
        }
        clock = newClock(maxOf(listeningUs, clock.endUs))
    }

    private fun give(codec: MediaCodec, data: ByteArray, n: Int, waitedUs: Long, patienceUs: Long) {
        // L'heure avance même si ce bloc est perdu : un trou, pas un décalage.
        val pts = clock.stamp(n / 2, CameraClock.nowUs(), waitedUs) ?: return
        var done = 0
        while (done < n) { // un encodeur peut n'accepter qu'une partie du bloc
            val i = codec.dequeueInputBuffer(patienceUs)
            if (i < 0) {
                refused++
                return
            }
            val at = pts + done / 2 * 1_000_000L / RATE
            val buf = codec.getInputBuffer(i)
            val len = minOf(n - done, buf?.capacity() ?: 0) and -2
            if (len > 0) buf!!.apply { clear() }.put(data, done, len)
            codec.queueInputBuffer(i, 0, len, at, 0)
            if (len == 0) return
            done += len
        }
    }

    private fun drain(codec: MediaCodec, writer: ExecutorService) {
        val info = MediaCodec.BufferInfo()
        var idle = 0
        try {
            while (idle <= 100) { // à l'arrêt, plus rien depuis 1 s : tout est écrit
                val i = codec.dequeueOutputBuffer(info, 10_000)
                idle = if (i >= 0 || running) 0 else idle + 1
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) muxers.forEach { it.setAudioFormat(codec.outputFormat) }
                if (i < 0) continue
                val buf = codec.getOutputBuffer(i)
                if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val sound = ByteArray(info.size)
                    buf.position(info.offset)
                    buf.get(sound)
                    write(writer, sound, info.presentationTimeUs, info.flags)
                }
                codec.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        } catch (e: IllegalStateException) { // encodeur perdu : le fil du son en crée un autre
            journal.note("son", "encodeur perdu", e)
        }
    }

    private fun write(writer: ExecutorService, sound: ByteArray, ptsUs: Long, flags: Int) = writer.execute {
        for (m in muxers) try {
            m.writeAudio(ByteBuffer.wrap(sound), MediaCodec.BufferInfo().apply { set(0, sound.size, ptsUs, flags) })
        } catch (e: Exception) {
            journal.note("son", "écriture refusée", e)
        }
    }

    /** Sur un téléphone surchargé, une image en moins se voit à peine, un mot en moins s'entend. */
    private fun urgent() = Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)

    private companion object {
        const val RATE = 48_000
        const val MUTE_US = 6_000_000L
        /** Sans micro au bout de ce temps, on filme sans son plutôt que rien. */
        const val OPEN_MS = 3_000L
        const val LAST_SOUND_MS = 3_000L
    }
}
