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
    private val onSegment: (File) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val cm = context.getSystemService(CameraManager::class.java)
    private val camThread = HandlerThread("camera").apply { start() }
    private val camHandler = Handler(camThread.looper)
    private val camExecutor = Executor { camHandler.post(it) }

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var encoder: MediaCodec? = null
    private var encoderSurface: Surface? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var muxer: SegmentMuxer? = null
    private var previewSurface: Surface? = null
    @Volatile private var running = false
    private var realtimeClock = false
    var codecName = ""; private set

    @SuppressLint("MissingPermission")
    fun start(withAudio: Boolean) {
        val camId = pickCamera()
        val ch = cm.getCameraCharacteristics(camId)
        realtimeClock = ch.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
            CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        val size = pickSize(ch)
        val sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val orientation = if (front) (360 - sensor) % 360 else sensor // téléphone tenu en portrait

        val mime = if (hasEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC)) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        codecName = if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) "HEVC" else "H.264"
        val pixels = size.width * size.height
        val bitrate = (if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) 3.0 else 5.0).times(pixels).toInt() // ≈6 / 10 Mb/s en 1080p
        val vf = MediaFormat.createVideoFormat(mime, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) // une image clé par seconde : coupes précises
        }
        muxer = SegmentMuxer(outDir, segmentSeconds * 1_000_000L, orientation, withAudio, onSegment)
        val enc = MediaCodec.createEncoderByType(mime)
        enc.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoderSurface = enc.createInputSurface()
        enc.start()
        encoder = enc
        running = true
        thread(name = "video-drain") { drain(enc, video = true) }
        if (withAudio) startAudio()

        cm.openCamera(camId, camExecutor, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) { device = d; configureSession() }
            override fun onDisconnected(d: CameraDevice) { d.close(); device = null; onError("Caméra déconnectée (utilisée par une autre app ?)") }
            override fun onError(d: CameraDevice, error: Int) { d.close(); device = null; onError("Erreur caméra $error") }
        })
    }

    /** Branche ou débranche l'aperçu à l'écran sans interrompre le fichier en cours. */
    fun setPreview(surface: Surface?) {
        camHandler.post {
            previewSurface = surface
            if (device != null) configureSession()
        }
    }

    private fun configureSession() {
        val d = device ?: return
        val enc = encoderSurface ?: return
        runCatching { session?.close() }
        val targets = listOfNotNull(enc, previewSurface?.takeIf { it.isValid })
        val cfg = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            targets.map { OutputConfiguration(it) },
            camExecutor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    val req = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        targets.forEach { addTarget(it) }
                        set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(30, 30))
                        set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                    }.build()
                    runCatching { s.setRepeatingRequest(req, null, camHandler) }
                        .onFailure { onError("Impossible de démarrer la capture : ${it.message}") }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (previewSurface != null) { previewSurface = null; configureSession() } // repli sans aperçu
                    else onError("Configuration caméra refusée")
                }
            })
        runCatching { d.createCaptureSession(cfg) }.onFailure { onError("Session caméra : ${it.message}") }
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
        thread(name = "audio-drain") { drain(aenc, video = false) }
    }

    private fun nowUs() = (if (realtimeClock) SystemClock.elapsedRealtimeNanos() else System.nanoTime()) / 1000

    private fun drain(codec: MediaCodec, video: Boolean) {
        val info = MediaCodec.BufferInfo()
        val m = muxer ?: return
        while (true) {
            val idx = try { codec.dequeueOutputBuffer(info, 10_000) } catch (e: IllegalStateException) { break }
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    if (video) m.setVideoFormat(codec.outputFormat) else m.setAudioFormat(codec.outputFormat)
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        runCatching { if (video) m.writeVideo(buf, info) else m.writeAudio(buf, info) }
                            .onFailure { Log.e("Temoin", "mux", it) }
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                !running && video -> {} // attend la fin de flux
            }
        }
    }

    fun stop() {
        running = false
        runCatching { session?.stopRepeating(); session?.close() }
        runCatching { device?.close() }
        session = null; device = null
        runCatching { encoder?.signalEndOfInputStream() }
        runCatching { audioRecord?.stop(); audioRecord?.release() }
        Thread.sleep(400) // laisse les fils de vidage écrire les dernières images
        runCatching { encoder?.stop(); encoder?.release() }
        runCatching { audioEncoder?.stop(); audioEncoder?.release() }
        runCatching { encoderSurface?.release() }
        muxer?.finish()
        encoder = null; audioEncoder = null; audioRecord = null; muxer = null
        camThread.quitSafely()
    }

    private fun pickCamera(): String {
        val want = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        return cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == want }
            ?: cm.cameraIdList.first()
    }

    private fun pickSize(ch: CameraCharacteristics): Size {
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        val sizes = map.getOutputSizes(MediaCodec::class.java)?.toList().orEmpty()
        return sizes.firstOrNull { it.width == 1920 && it.height == 1080 }
            ?: sizes.filter { it.width * 9 == it.height * 16 && it.width <= 1920 }.maxByOrNull { it.width }
            ?: sizes.filter { it.width <= 1920 }.maxByOrNull { it.width * it.height }
            ?: Size(1280, 720)
    }

    private fun hasEncoder(mime: String) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
        info.isEncoder && info.isHardwareAccelerated && info.supportedTypes.any { it.equals(mime, true) }
    }
}
