package org.temoin

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import java.io.File
import java.util.concurrent.Executor
import kotlin.concurrent.thread

/**
 * Capture Camera2 → encodeur matériel (HEVC si disponible, sinon H.264) + son AAC,
 * découpés en segments par [SegmentMuxer]. Réglage par défaut retenu (Q14 : 1080p 30 i/s HEVC).
 * L'aperçu à l'écran est facultatif : l'enregistrement continue écran éteint ou app en arrière-plan.
 */
class CameraRecorder(
    private val context: Context,
    private val outDir: File,
    private val segmentSeconds: Int,
    private val front: Boolean,
    private val onSegment: (File, Long) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val cm = context.getSystemService(CameraManager::class.java)
    private val camThread = HandlerThread("camera").apply { start() }
    private val camHandler = Handler(camThread.looper)
    private val camExecutor = Executor { camHandler.post(it) }

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    /** Une sortie vidéo = un encodeur + sa surface + son découpeur en segments. */
    private class VideoOut(val name: String, val codec: MediaCodec, val surface: Surface, val muxer: SegmentMuxer)
    private val outs = mutableListOf<VideoOut>()
    private var light: VideoOut? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var previewSurface: Surface? = null
    /** Numéro de la configuration en cours : une réponse d'une configuration plus ancienne est ignorée. */
    private var generation = 0
    @Volatile private var running = false
    private var realtimeClock = false
    var codecName = ""; private set

    /** Vrai si la version légère (envoyée en priorité) a pu être activée. */
    val hasLight get() = light != null

    @SuppressLint("MissingPermission")
    fun start(withAudio: Boolean, withLight: Boolean, lightDir: File?, wholeFile: File?, onLightSegment: (File, Long) -> Unit) {
        val camId = pickCamera()
        val ch = cm.getCameraCharacteristics(camId)
        realtimeClock = ch.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
            CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        val sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val orientation = if (front) (360 - sensor) % 360 else sensor // téléphone tenu en portrait

        val hevc = hasEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC)
        codecName = if (hevc) "HEVC" else "H.264"
        val full = pickSize(ch, 1920)
        outs += makeOut("full", if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC,
            full, if (hevc) 3.0 else 5.0, outDir, orientation, withAudio, onSegment, wholeFile) // ≈6 / 10 Mb/s en 1080p
        if (withLight && lightDir != null) {
            // Version légère : H.264 (lisible partout), ≈0,7 Mb/s en 640×360, pour passer même en 4G faible.
            runCatching {
                makeOut("light", MediaFormat.MIMETYPE_VIDEO_AVC, pickSize(ch, 640), 3.0, lightDir, orientation, withAudio, onLightSegment)
            }.onSuccess { light = it; outs += it }
                .onFailure { Log.w("Temoin", "version légère indisponible", it) }
        }
        running = true
        outs.forEach { o -> thread(name = "drain-${o.name}") { drain(o.codec, video = true, target = listOf(o.muxer)) } }
        if (withAudio) startAudio()

        cm.openCamera(camId, camExecutor, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) { device = d; configureSession() }
            override fun onDisconnected(d: CameraDevice) { d.close(); device = null; onError("Caméra déconnectée (utilisée par une autre app ?)") }
            override fun onError(d: CameraDevice, error: Int) { d.close(); device = null; onError("Erreur caméra $error") }
        })
    }

    private fun makeOut(name: String, mime: String, size: Size, bitsPerPixel: Double, dir: File, orientation: Int,
                        audio: Boolean, cb: (File, Long) -> Unit, whole: File? = null): VideoOut {
        val vf = MediaFormat.createVideoFormat(mime, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, (bitsPerPixel * size.width * size.height).toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) // une image clé par seconde : coupes précises
        }
        val enc = MediaCodec.createEncoderByType(mime)
        try {
            enc.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = enc.createInputSurface()
            enc.start()
            return VideoOut(name, enc, surface, SegmentMuxer(dir, segmentSeconds * 1_000_000L, orientation, audio, whole, cb))
        } catch (e: Exception) { enc.release(); throw e }
    }

    /** Branche ou débranche l'aperçu à l'écran sans interrompre le fichier en cours. */
    fun setPreview(surface: Surface?) {
        camHandler.post {
            if (previewSurface === surface) return@post // même surface : rien à reconfigurer
            previewSurface = surface
            if (device != null) configureSession()
        }
    }

    private fun configureSession() {
        val d = device ?: return
        if (outs.isEmpty()) return
        runCatching { session?.close() }
        session = null
        val gen = ++generation
        val targets = outs.map { it.surface } + listOfNotNull(previewSurface?.takeIf { it.isValid })
        val cfg = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            targets.map { OutputConfiguration(it) },
            camExecutor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (gen != generation || device == null) { runCatching { s.close() }; return } // configuration périmée
                    session = s
                    val req = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        targets.forEach { addTarget(it) }
                        set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(30, 30))
                        set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                    }.build()
                    runCatching { s.setRepeatingRequest(req, null, camHandler) }
                        .onFailure { if (gen == generation) onError("Impossible de démarrer la capture : ${it.message}") }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (gen != generation) return
                    // Replis successifs : d'abord sans aperçu, puis sans version légère. L'enregistrement principal passe avant tout.
                    when {
                        previewSurface != null -> { previewSurface = null; configureSession() }
                        light != null -> { dropLight(); configureSession() }
                        else -> onError("Configuration caméra refusée")
                    }
                }
            })
        runCatching { d.createCaptureSession(cfg) }.onFailure { onError("Session caméra : ${it.message}") }
    }

    private fun dropLight() {
        val l = light ?: return
        light = null
        outs.remove(l)
        onError("Version légère désactivée sur ce téléphone : envoi en pleine qualité uniquement")
        thread { runCatching { l.codec.signalEndOfInputStream() }; Thread.sleep(300); runCatching { l.codec.stop(); l.codec.release() }; l.muxer.finish() }
    }

    @SuppressLint("MissingPermission")
    private fun startAudio() {
        val rate = 48_000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.CAMCORDER, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 4)
        }.getOrNull()
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) { onError("Micro indisponible : vidéo sans son"); return }
        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 4)
        }
        val aenc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        aenc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        aenc.start()
        audioEncoder = aenc; audioRecord = rec
        rec.startRecording()
        thread(name = "audio-feed") {
            val startUs = nowUs()
            var frames = 0L
            val tmp = ByteArray(minBuf)
            while (running) {
                val n = rec.read(tmp, 0, tmp.size)
                if (n <= 0) continue
                val idx = aenc.dequeueInputBuffer(10_000)
                if (idx < 0) continue
                val ib = aenc.getInputBuffer(idx) ?: continue
                ib.clear(); ib.put(tmp, 0, minOf(n, ib.remaining()))
                aenc.queueInputBuffer(idx, 0, minOf(n, ib.capacity()), startUs + frames * 1_000_000L / rate, 0)
                frames += n / 2
            }
            val idx = aenc.dequeueInputBuffer(50_000)
            if (idx >= 0) aenc.queueInputBuffer(idx, 0, 0, startUs + frames * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        thread(name = "audio-drain") { drain(aenc, video = false, target = outs.map { it.muxer }) }
    }

    private fun nowUs() = (if (realtimeClock) SystemClock.elapsedRealtimeNanos() else System.nanoTime()) / 1000

    private fun drain(codec: MediaCodec, video: Boolean, target: List<SegmentMuxer>) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val idx = try { codec.dequeueOutputBuffer(info, 10_000) } catch (e: IllegalStateException) { break }
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    target.forEach { m -> if (video) m.setVideoFormat(codec.outputFormat) else m.setAudioFormat(codec.outputFormat) }
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        for (m in target) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            runCatching { if (video) m.writeVideo(buf, info) else m.writeAudio(buf, info) }
                                .onFailure { Log.e("Temoin", "mux", it) }
                        }
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
    }

    fun stop() {
        running = false
        runCatching { session?.stopRepeating(); session?.close() }
        runCatching { device?.close() }
        session = null; device = null
        outs.forEach { runCatching { it.codec.signalEndOfInputStream() } }
        runCatching { audioRecord?.stop(); audioRecord?.release() }
        Thread.sleep(400) // laisse les fils de vidage écrire les dernières images
        outs.forEach { o ->
            runCatching { o.codec.stop(); o.codec.release() }
            runCatching { o.surface.release() }
        }
        runCatching { audioEncoder?.stop(); audioEncoder?.release() }
        outs.forEach { it.muxer.finish() }
        outs.clear(); light = null; audioEncoder = null; audioRecord = null
        camThread.quitSafely()
    }

    private fun pickCamera(): String {
        val want = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        return cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == want }
            ?: cm.cameraIdList.first()
    }

    private fun pickSize(ch: CameraCharacteristics, maxWidth: Int): Size {
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        val sizes = map.getOutputSizes(MediaCodec::class.java)?.toList().orEmpty()
        return sizes.filter { it.width * 9 == it.height * 16 && it.width <= maxWidth }.maxByOrNull { it.width }
            ?: sizes.filter { it.width <= maxWidth }.maxByOrNull { it.width * it.height }
            ?: sizes.minByOrNull { it.width * it.height }
            ?: Size(1280, 720)
    }

    private fun hasEncoder(mime: String) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
        info.isEncoder && info.isHardwareAccelerated && info.supportedTypes.any { it.equals(mime, true) }
    }
}
