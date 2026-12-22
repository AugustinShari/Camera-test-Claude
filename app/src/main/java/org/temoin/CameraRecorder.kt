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
import android.os.Bundle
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
 * Capture Camera2 → encodeurs matériels (HEVC si disponible, sinon H.264) + son AAC partagé,
 * découpés en segments par [SegmentMuxer].
 *
 * Deux modes :
 * - une caméra : pleine qualité 1080p + version légère 360p (Q22), bascule avant/arrière possible en cours de prise (Q16B) ;
 * - double caméra (Q15A) : avant ET arrière en même temps, chacune dans ses propres fichiers (1080p max,
 *   limite garantie par Android en simultané) ; pas de version légère (trop de flux pour la plupart des téléphones).
 * L'aperçu à l'écran est facultatif : l'enregistrement continue écran éteint ou app en arrière-plan.
 */
class CameraRecorder(
    private val context: Context,
    private val segmentSeconds: Int,
    private val onError: (String) -> Unit,
) {
    /** Description d'une sortie demandée par le service. */
    class Target(val dir: File, val whole: File?, val onSegment: (File, Long, Long) -> Unit)

    private val cm = context.getSystemService(CameraManager::class.java)
    private val camThread = HandlerThread("camera").apply { start() }
    private val camHandler = Handler(camThread.looper)
    private val camExecutor = Executor { camHandler.post(it) }

    /** Une sortie vidéo = un encodeur + sa surface + son découpeur en segments. */
    private class VideoOut(val name: String, val codec: MediaCodec, val surface: Surface, val muxer: SegmentMuxer) {
        /** Fil qui vide l'encodeur ; il se termine de lui-même après la dernière image. */
        @Volatile var drainer: Thread? = null
    }

    /** Une caméra ouverte, avec ses sorties. */
    private inner class CamUnit(var camId: String, var facing: Int, val outs: MutableList<VideoOut>, val hasPreview: Boolean) {
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        @Volatile var generation = 0
        @Volatile var closing = false
    }

    private val units = mutableListOf<CamUnit>()
    private val allOuts = mutableListOf<VideoOut>()
    private var light: VideoOut? = null
    private var audioEncoder: MediaCodec? = null
    @Volatile private var audioRecord: AudioRecord? = null
    private val audioThreads = mutableListOf<Thread>()
    private var previewSurface: Surface? = null
    @Volatile private var running = false
    var codecName = ""; private set
    var dual = false; private set
    val hasLight get() = light != null

    companion object {
        /** Attente maximale des dernières images à l'arrêt (un téléphone chargé a du retard d'encodage). */
        private const val LAST_FRAMES_MS = 3_000L

        /**
         * Correction à ajouter à l'heure d'une image pour la ramener sur l'horloge du son (monotone). Une image vient d'être filmée :
         * si son heure n'est pas celle de l'instant, la caméra compte sur une autre horloge (temps écoulé depuis le démarrage, veille
         * comprise, ou horloge propre à l'appareil). Sans correction, son et image ne se rejoindraient jamais et rien ne serait écrit.
         */
        internal fun clockShift(ptsUs: Long, monotonicUs: Long, bootUs: Long): Long {
            val recent = -200_000L..3_000_000L
            return when {
                monotonicUs - ptsUs in recent -> 0
                bootUs - ptsUs in recent -> monotonicUs - bootUs
                else -> monotonicUs - ptsUs
            }
        }

        /** Vrai si Android annonce une paire avant + arrière utilisable en même temps. */
        fun dualSupported(c: Context): Boolean = runCatching {
            val cm = c.getSystemService(CameraManager::class.java)
            cm.concurrentCameraIds.any { set ->
                val f = set.map { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) }
                CameraCharacteristics.LENS_FACING_BACK in f && CameraCharacteristics.LENS_FACING_FRONT in f
            }
        }.getOrDefault(false)
    }

    /** Paire (arrière, avant) utilisable en simultané, ou null. Vérifie la liste officielle, pas seulement le drapeau. */
    fun concurrentPair(): Pair<String, String>? = runCatching {
        cm.concurrentCameraIds.firstNotNullOfOrNull { set ->
            val back = set.firstOrNull { facing(it) == CameraCharacteristics.LENS_FACING_BACK }
            val front = set.firstOrNull { facing(it) == CameraCharacteristics.LENS_FACING_FRONT }
            if (back != null && front != null) back to front else null
        }
    }.getOrNull()

    private fun facing(id: String) = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)

    @SuppressLint("MissingPermission")
    fun start(withAudio: Boolean, front: Boolean, main: Target, light: Target?, frontTarget: Target?, wantDual: Boolean) {
        // En cas d'échec à mi-chemin, tout libérer (micro, encodeurs, caméras, fil) avant de signaler l'erreur.
        try { startInternal(withAudio, front, main, light, frontTarget, wantDual) }
        catch (e: Throwable) { runCatching { stop() }; throw e }
    }

    @SuppressLint("MissingPermission")
    private fun startInternal(withAudio: Boolean, front: Boolean, main: Target, light: Target?, frontTarget: Target?, wantDual: Boolean) {
        val hevc = hasEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC)
        codecName = if (hevc) "HEVC" else "H.264"
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val bpp = if (hevc) 3.0 else 5.0 // ≈6 / 10 Mb/s en 1080p
        val pair = if (wantDual && frontTarget != null) concurrentPair() else null

        if (pair != null) {
            // Double caméra : deux encodeurs pleine qualité. Si le second ne peut pas être créé, repli sur une caméra.
            val (backId, frontId) = pair
            val backOut = makeOut("arriere", mime, pickSize(backId, 1920), bpp, main, orientationFor(backId), withAudio)
            val frontOut = runCatching { makeOut("avant", mime, pickSize(frontId, 1920), bpp, frontTarget!!, orientationFor(frontId), withAudio) }
                .onFailure { onError("Double caméra impossible sur ce téléphone (encodeur) : une seule caméra") }.getOrNull()
            units += CamUnit(backId, CameraCharacteristics.LENS_FACING_BACK, mutableListOf(backOut), hasPreview = true)
            allOuts += backOut
            if (frontOut != null) {
                units += CamUnit(frontId, CameraCharacteristics.LENS_FACING_FRONT, mutableListOf(frontOut), hasPreview = false)
                allOuts += frontOut
                dual = true
            }
        } else {
            if (wantDual) onError("Ce téléphone ne permet pas de filmer avec les deux caméras en même temps : une seule caméra, bascule possible")
            val id = pickCamera(if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK)
            val full = makeOut("pleine", mime, pickSize(id, 1920), bpp, main, orientationFor(id), withAudio)
            val outs = mutableListOf(full)
            if (light != null) {
                // Version légère : H.264 (lisible partout), ≈0,7 Mb/s en 640×360, pour passer même en 4G faible.
                runCatching { makeOut("legere", MediaFormat.MIMETYPE_VIDEO_AVC, pickSize(id, 640), 3.0, light, orientationFor(id), withAudio) }
                    .onSuccess { this.light = it; outs += it }
                    .onFailure { Log.w("Temoin", "version légère indisponible", it) }
            }
            units += CamUnit(id, facing(id) ?: CameraCharacteristics.LENS_FACING_BACK, outs, hasPreview = true)
            allOuts += outs
        }
        running = true
        allOuts.forEach { o -> o.drainer = thread(name = "drain-${o.name}") { drain(o.codec, o.name, listOf(o.muxer)) } }
        if (withAudio) startAudio()
        units.forEach { open(it) }
    }

    @SuppressLint("MissingPermission")
    private fun open(u: CamUnit) {
        if (!running || u.closing) return
        cm.openCamera(u.camId, camExecutor, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) {
                if (!running || u.closing) { d.close(); return }
                u.device = d; configure(u)
            }
            override fun onDisconnected(d: CameraDevice) { d.close(); if (u.device === d) u.device = null; lost(u, "Caméra prise par une autre app") }
            override fun onError(d: CameraDevice, error: Int) { d.close(); if (u.device === d) u.device = null; lost(u, "Erreur caméra $error") }
        })
    }

    /**
     * Caméra perdue en pleine prise : la caméra avant (double caméra) est abandonnée ; la caméra principale est
     * rouverte toutes les 2 s tant que la prise continue. Les encodeurs et le son ne s'arrêtent pas.
     */
    private fun lost(u: CamUnit, why: String) {
        if (u.closing || !running) return
        if (dual && !u.hasPreview) { dropFront("$why : la caméra avant est coupée, la caméra arrière continue"); return }
        onError("$why : reconnexion automatique…")
        camHandler.postDelayed({ if (running && !u.closing && u.device == null) runCatching { open(u) } }, 2000)
    }

    private fun requestKeyFrame(o: VideoOut) =
        runCatching { o.codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }

    /** Branche ou débranche l'aperçu à l'écran sans interrompre le fichier en cours. */
    fun setPreview(surface: Surface?) {
        camHandler.post {
            if (previewSurface === surface) return@post // même surface : rien à reconfigurer
            previewSurface = surface
            units.filter { it.hasPreview && it.device != null }.forEach { configure(it) }
        }
    }

    private fun configure(u: CamUnit) {
        val d = u.device ?: return
        if (u.outs.isEmpty()) return
        runCatching { u.session?.close() }
        u.session = null
        val gen = ++u.generation
        val preview = previewSurface?.takeIf { u.hasPreview && it.isValid }
        val targets = u.outs.map { it.surface } + listOfNotNull(preview)
        val outputs = targets.map { t ->
            OutputConfiguration(t).apply {
                // Base de temps explicite (Android 13+) pour les encodeurs : la même que celle du son.
                if (android.os.Build.VERSION.SDK_INT >= 33 && t !== preview) timestampBase = OutputConfiguration.TIMESTAMP_BASE_MONOTONIC
            }
        }
        val cfg = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, camExecutor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (gen != u.generation || u.device == null || u.closing || !running) { runCatching { s.close() }; return } // configuration périmée
                    u.session = s
                    runCatching {
                        val req = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            targets.forEach { addTarget(it) }
                            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(30, 30))
                            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                        }.build()
                        s.setRepeatingRequest(req, null, camHandler)
                        u.outs.forEach { o -> requestKeyFrame(o) } // reprise nette après une reconnexion
                    }.onFailure { if (gen == u.generation && !u.closing) onError("Impossible de démarrer la capture : ${it.message}") }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (gen != u.generation) return
                    // Replis successifs : sans aperçu, puis sans version légère, puis (double caméra) sans caméra avant.
                    when {
                        preview != null -> { previewSurface = null; configure(u) }
                        light != null && u.outs.contains(light) -> { dropLight(u); configure(u) }
                        dual && !u.hasPreview -> dropFront("Le téléphone refuse les deux caméras en même temps : la caméra arrière continue seule")
                        else -> onError("Configuration caméra refusée")
                    }
                }
            })
        runCatching { d.createCaptureSession(cfg) }.onFailure { onError("Session caméra : ${it.message}") }
    }

    /**
     * Bascule avant ↔ arrière pendant la prise (mode une caméra). Les encodeurs continuent : pas de nouveau
     * fichier à gérer pour l'utilisateur ; une nouvelle partie commence avec la bonne rotation.
     */
    fun switchCamera() = camHandler.post {
        val u = units.singleOrNull() ?: return@post
        if (dual) return@post
        val want = if (u.facing == CameraCharacteristics.LENS_FACING_BACK) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val id = runCatching { pickCamera(want) }.getOrNull() ?: return@post
        if (id == u.camId) { onError("Pas d'autre caméra sur ce téléphone"); return@post }
        val ok = u.outs.all { o -> supportsSize(id, o) }
        if (!ok) { onError("L'autre caméra ne gère pas cette résolution : bascule impossible"); return@post }
        u.generation++ // invalide les réponses de l'ancienne session
        runCatching { u.session?.close() }; u.session = null
        runCatching { u.device?.close() }; u.device = null
        u.camId = id; u.facing = want
        val t = nowUs()
        u.outs.forEach { o -> o.muxer.changeOrientation(orientationFor(id), t); requestKeyFrame(o) }
        runCatching { open(u) }.onFailure { onError("Bascule impossible : ${it.message}") }
        // Image clé demandée à nouveau dès que la nouvelle caméra envoie des images.
        camHandler.postDelayed({ u.outs.forEach { o -> requestKeyFrame(o) } }, 600)
    }

    /** Coupe la caméra avant en double caméra (chauffe ou erreur, Q17C) ; la caméra principale continue. */
    fun dropFront(reason: String) = camHandler.post {
        if (!dual) return@post
        val u = units.firstOrNull { !it.hasPreview } ?: return@post
        dual = false
        u.closing = true
        units.remove(u)
        runCatching { u.session?.close() }; runCatching { u.device?.close() }
        onError(reason)
        u.outs.forEach { o -> allOuts.remove(o) }
        thread { u.outs.forEach { o -> stopOut(o) } }
    }

    val isDual get() = dual

    private fun dropLight(u: CamUnit) {
        val l = light ?: return
        light = null
        u.outs.remove(l); allOuts.remove(l)
        onError("Version légère désactivée sur ce téléphone : envoi en pleine qualité uniquement")
        thread { stopOut(l) }
    }

    private fun stopOut(o: VideoOut) {
        runCatching { o.codec.signalEndOfInputStream() }
        o.drainer?.join(LAST_FRAMES_MS)
        runCatching { o.codec.stop() }; runCatching { o.codec.release() }
        runCatching { o.surface.release() }
        val p = o.muxer.finish()
        synchronized(frontParts) { frontParts += p }
    }

    /** Parties du fichier complet des sorties arrêtées en cours de prise (caméra avant coupée). */
    private val frontParts = mutableListOf<File>()

    private fun makeOut(name: String, mime: String, size: Size, bitsPerPixel: Double, t: Target, orientation: Int, audio: Boolean): VideoOut {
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
            return VideoOut(name, enc, surface, SegmentMuxer(t.dir, segmentSeconds * 1_000_000L, orientation, audio, t.whole, t.onSegment))
        } catch (e: Exception) { enc.release(); throw e }
    }

    @SuppressLint("MissingPermission")
    private fun startAudio() {
        val rate = 48_000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        fun mic(): AudioRecord? = runCatching {
            AudioRecord(MediaRecorder.AudioSource.CAMCORDER, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 4)
        }.getOrNull()?.let { r -> if (r.state == AudioRecord.STATE_INITIALIZED) r else { r.release(); null } }
        val rec = mic() ?: run { noAudio(); return }
        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 4)
        }
        val aenc = try {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply { configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); start() }
        } catch (e: Exception) { rec.release(); noAudio(); return }
        audioEncoder = aenc; audioRecord = rec
        runCatching { rec.startRecording() }
        fun feed() {
            var startUs = nowUs()
            var frames = 0L
            val tmp = ByteArray(minBuf)
            while (running) {
                val n = audioRecord?.read(tmp, 0, tmp.size) ?: -1
                if (n <= 0) {
                    // Micro perdu (repris par le système, périphérique débranché) : en rouvrir un, à l'heure juste. L'image, elle, continue.
                    if (!running) break
                    runCatching { audioRecord?.release() }; audioRecord = null
                    Thread.sleep(500)
                    if (running) audioRecord = mic()?.also { r -> runCatching { r.startRecording() } }
                    startUs = maxOf(nowUs(), startUs + frames * 1_000_000L / rate); frames = 0
                    continue
                }
                // L'horodatage avance même si ce bloc est perdu : un trou plutôt qu'un décalage du son.
                val pts = startUs + frames * 1_000_000L / rate
                frames += n / 2
                val idx = runCatching { aenc.dequeueInputBuffer(10_000) }.getOrDefault(-1)
                if (idx < 0) continue
                val ib = aenc.getInputBuffer(idx)
                if (ib == null) { aenc.queueInputBuffer(idx, 0, 0, pts, 0); continue }
                ib.clear(); val len = minOf(n, ib.remaining()); ib.put(tmp, 0, len)
                aenc.queueInputBuffer(idx, 0, len, pts, 0)
            }
            val idx = aenc.dequeueInputBuffer(50_000)
            if (idx >= 0) aenc.queueInputBuffer(idx, 0, 0, startUs + frames * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        // Une panne du son ne doit jamais arrêter l'app : l'image compte plus.
        audioThreads += thread(name = "audio-feed") { runCatching { feed() }.onFailure { if (running) { Log.w("Temoin", "son", it); onError("Son interrompu : la vidéo continue sans son") } } }
        val muxers = allOuts.map { it.muxer } // son partagé par toutes les sorties (arrière, avant, légère)
        audioThreads += thread(name = "audio-drain") { drain(aenc, null, muxers) }
    }

    /** Les images arrivent dans l'encodeur en CLOCK_MONOTONIC : le son doit être horodaté sur la même horloge. */
    private fun noAudio() {
        allOuts.forEach { it.muxer.disableAudio() }
        onError("Micro indisponible : vidéo sans son")
    }

    private fun nowUs() = System.nanoTime() / 1000

    /** Correction d'horloge des images ([clockShift]), commune à toutes les sorties pour que HD et version légère restent calées. */
    private var shiftUs: Long? = null
    private val clockLock = Any() // pas celui de stop(), qui attend justement ces fils
    private fun onAudioClock(name: String, ptsUs: Long): Long = synchronized(clockLock) {
        val now = nowUs(); val known = shiftUs
        if (known != null && now - (ptsUs + known) in -1_000_000L..8_000_000L) return ptsUs + known
        val boot = SystemClock.elapsedRealtimeNanos() / 1000
        val shift = clockShift(ptsUs, now, boot).also { shiftUs = it }
        Log.i("Temoin", "horloge de la caméra ($name) : image à $ptsUs µs, son à $now, système à $boot, correction $shift")
        ptsUs + shift
    }

    /** Vide un encodeur (image si [video] porte son nom, son sinon). Ne laisse sortir aucune erreur : elle fermerait l'app en pleine prise. */
    private fun drain(codec: MediaCodec, video: String?, target: List<SegmentMuxer>) {
        // L'encodeur peut être arrêté à tout instant par un autre fil : chacun de ses appels peut alors échouer.
        try { drainLoop(codec, video, target) } catch (e: Exception) {
            Log.w("Temoin", "encodeur ${video ?: "son"}", e)
            if (running && allOuts.any { it.name == video }) onError("Encodeur arrêté par le système : ${e.message}")
        }
    }

    private fun drainLoop(codec: MediaCodec, video: String?, target: List<SegmentMuxer>) {
        val info = MediaCodec.BufferInfo()
        var askedUs = 0L
        var idle = 0
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, 10_000)
            idle = if (idx >= 0 || running) 0 else idle + 1
            if (idle > 100) break // à l'arrêt, plus rien depuis 1 s : tout est écrit
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    target.forEach { m -> if (video != null) m.setVideoFormat(codec.outputFormat) else m.setAudioFormat(codec.outputFormat) }
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        if (video != null) info.presentationTimeUs = onAudioClock(video, info.presentationTimeUs)
                        for (m in target) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            runCatching { if (video != null) m.writeVideo(buf, info) else m.writeAudio(buf, info) }
                                .onFailure { Log.e("Temoin", "mux", it) }
                        }
                        // Image clé attendue pour couper, mais pas encore venue : certains encodeurs ignorent la cadence demandée
                        // (vu sur Android 11), ou filment moins vite que prévu. Sans cette demande, le morceau ne partirait jamais.
                        if (video != null && info.presentationTimeUs - askedUs > 300_000 && target.any { it.cutDue(info.presentationTimeUs) }) {
                            askedUs = info.presentationTimeUs
                            runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
                        }
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
    }

    /** Arrête tout ; renvoie les parties valides des fichiers complets (toutes caméras). */
    private var stopped = false

    @Synchronized
    fun stop(): List<File> {
        if (stopped) return emptyList()
        stopped = true
        running = false
        units.forEach { u -> u.closing = true; runCatching { u.session?.stopRepeating(); u.session?.close() }; runCatching { u.device?.close() } }
        allOuts.forEach { runCatching { it.codec.signalEndOfInputStream() } }
        runCatching { audioRecord?.stop() } // libère le fil du son s'il attend le micro
        // Les fils de vidage s'arrêtent d'eux-mêmes une fois la dernière image et le dernier son écrits.
        val limit = System.nanoTime() + LAST_FRAMES_MS * 1_000_000
        (allOuts.mapNotNull { it.drainer } + audioThreads).forEach { it.join(((limit - System.nanoTime()) / 1_000_000).coerceAtLeast(1)) }
        runCatching { audioRecord?.release() }
        allOuts.forEach { o -> runCatching { o.codec.stop() }; runCatching { o.codec.release() }; runCatching { o.surface.release() } }
        runCatching { audioEncoder?.stop() }; runCatching { audioEncoder?.release() }
        val parts = allOuts.flatMap { it.muxer.finish() } + synchronized(frontParts) { frontParts.toList() }
        units.clear(); allOuts.clear(); light = null; audioEncoder = null; audioRecord = null
        camThread.quitSafely()
        return parts
    }

    private fun orientationFor(id: String): Int {
        // Téléphone tenu en portrait (rotation 0) : l'indication de rotation vaut l'orientation du capteur, avant comme arrière
        // (formules Android : avant (capteur + rotation) % 360, arrière (capteur - rotation + 360) % 360).
        return cm.getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    }

    private fun pickCamera(want: Int): String =
        cm.cameraIdList.firstOrNull { facing(it) == want } ?: cm.cameraIdList.first()

    private fun sizes(id: String) = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        .getOutputSizes(MediaCodec::class.java)?.toList().orEmpty()

    private fun supportsSize(id: String, o: VideoOut): Boolean {
        val f = o.codec.inputFormat
        return sizes(id).any { it.width == f.getInteger(MediaFormat.KEY_WIDTH) && it.height == f.getInteger(MediaFormat.KEY_HEIGHT) }
    }

    private fun pickSize(id: String, maxWidth: Int): Size {
        val s = sizes(id)
        return s.filter { it.width * 9 == it.height * 16 && it.width <= maxWidth }.maxByOrNull { it.width }
            ?: s.filter { it.width <= maxWidth }.maxByOrNull { it.width * it.height }
            ?: s.minByOrNull { it.width * it.height }
            ?: Size(1280, 720)
    }

    private fun hasEncoder(mime: String) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
        info.isEncoder && info.isHardwareAccelerated && info.supportedTypes.any { it.equals(mime, true) }
    }
}
