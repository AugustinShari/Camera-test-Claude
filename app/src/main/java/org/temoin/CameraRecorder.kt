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
import java.util.concurrent.CopyOnWriteArrayList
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
    /** Message pour l'utilisateur ; null quand le dernier incident est réparé. */
    private val onError: (String?) -> Unit,
) {
    /** Description d'une sortie demandée par le service. [onEnded] : cette sortie s'est arrêtée avant la fin de la prise. */
    class Target(val dir: File, val whole: File?, val onEnded: () -> Unit = {}, val onSegment: (File, Long, Long) -> Unit)

    private val cm = context.getSystemService(CameraManager::class.java)
    private val camThread = HandlerThread("camera").apply { start() }
    private val camHandler = Handler(camThread.looper)
    private val camExecutor = Executor { camHandler.post(it) }

    /** Une sortie vidéo = un encodeur + sa surface + son découpeur en segments. L'encodeur peut être remplacé en cours de prise, pas le découpeur. */
    private class VideoOut(val name: String, val mime: String, val size: Size, val bitsPerPixel: Double, val muxer: SegmentMuxer, val onEnded: () -> Unit,
                           @Volatile var codec: MediaCodec, @Volatile var surface: Surface) {
        /** Fil qui vide l'encodeur ; il se termine de lui-même après la dernière image. */
        @Volatile var drainer: Thread? = null
        /** Faux pendant le remplacement d'un encodeur perdu. */
        @Volatile var alive = true
        @Volatile var lastImageNs = System.nanoTime()
        /** Dernière image vraiment sortie de l'encodeur ([lastImageNs] est aussi remis à l'heure à chaque reconnexion, pour laisser du temps). */
        @Volatile var imageNs = 0L
        var bornNs = System.nanoTime()
        var failures = 0
    }

    /** Une caméra ouverte, avec ses sorties. */
    private inner class CamUnit(var camId: String, var facing: Int, outs: List<VideoOut>, val hasPreview: Boolean) {
        val outs = CopyOnWriteArrayList(outs)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        @Volatile var generation = 0
        @Volatile var closing = false
        /** Numéro de la dernière ouverture demandée : la réponse d'une ouverture plus ancienne est ignorée. */
        @Volatile var turn = 0
        @Volatile var opening = false
        /** Un incident a été annoncé : le dire aussi quand il est réparé. */
        @Volatile var interrupted = false
        /** La caméra a déjà filmé avec ces encodeurs / ils viennent d'être remplacés après un refus / le service caméra d'Android est mort. */
        @Volatile var worked = false
        @Volatile var renewed = false
        @Volatile var serviceDied = false
        var quiet = 0
    }

    private val units = CopyOnWriteArrayList<CamUnit>()
    private val allOuts = CopyOnWriteArrayList<VideoOut>()
    private var light: VideoOut? = null
    @Volatile private var audioRecord: AudioRecord? = null
    private val audioThreads = mutableListOf<Thread>()
    private var previewSurface: Surface? = null
    /** Aperçu retiré pour sauver la prise (session refusée), et depuis quand : remis dès que la caméra tourne de nouveau. */
    private var lostPreview: Surface? = null; private var previewLostNs = 0L; private var previewLosses = 0
    @Volatile private var running = false
    var codecName = ""; private set
    var dual = false; private set
    val hasLight get() = light != null

    companion object {
        /** Attente maximale des dernières images à l'arrêt (un téléphone chargé a du retard d'encodage). */
        private const val LAST_FRAMES_MS = 3_000L
        private const val MUTE_US = 6_000_000L
        /** Sans aucune image pendant ce temps, la caméra est rouverte. */
        private const val QUIET_NS = 8_000_000_000L
        /** Place laissée libre sur le téléphone : la pleine qualité s'arrête la première, la version légère continue. */
        private const val RESERVE_FULL = 150L * 1024 * 1024
        private const val RESERVE_LIGHT = 40L * 1024 * 1024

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
            units += CamUnit(backId, CameraCharacteristics.LENS_FACING_BACK, listOf(backOut), hasPreview = true)
            allOuts += backOut
            if (frontOut != null) {
                units += CamUnit(frontId, CameraCharacteristics.LENS_FACING_FRONT, listOf(frontOut), hasPreview = false)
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
        allOuts.forEach { startDrain(it) }
        if (withAudio) startAudio()
        units.forEach { open(it) }
        camHandler.postDelayed(watchdog, 2_000)
    }

    @SuppressLint("MissingPermission")
    private fun open(u: CamUnit) {
        if (!running || u.closing) return
        val turn = ++u.turn; u.opening = true
        u.outs.forEach { it.lastImageNs = System.nanoTime() }
        fun gone(d: CameraDevice, why: String) {
            d.close()
            if (turn != u.turn) return // une autre ouverture a pris la suite
            u.opening = false; u.device = null; u.session = null; lost(u, why)
        }
        try {
            cm.openCamera(u.camId, camExecutor, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (!running || u.closing || turn != u.turn) { d.close(); return }
                    u.opening = false; u.device = d; configure(u)
                }
                override fun onDisconnected(d: CameraDevice) = gone(d, "Caméra prise par une autre app")
                override fun onError(d: CameraDevice, error: Int) { if (error == ERROR_CAMERA_SERVICE) { u.serviceDied = true; u.renewed = false }; gone(d, "Erreur caméra $error") }
            })
        } catch (e: Exception) { u.opening = false; throw e }
    }

    /**
     * Caméra perdue en pleine prise : la caméra avant (double caméra) est abandonnée ; la caméra principale est
     * rouverte toutes les 2 s tant que la prise continue. Les encodeurs et le son ne s'arrêtent pas.
     */
    private fun lost(u: CamUnit, why: String, delayMs: Long = 2_000) {
        if (u.closing || !running) return
        if (dual && !u.hasPreview) { dropFront("$why : la caméra avant est coupée, la caméra arrière continue"); return }
        u.interrupted = true
        onError("$why : reconnexion automatique…")
        camHandler.removeCallbacksAndMessages(u) // un seul essai en attente à la fois
        camHandler.postDelayed({
            if (running && !u.closing && u.device == null && !u.opening) runCatching { open(u) }.onFailure { lost(u, why) } // caméra pas encore revenue : essayer encore
        }, u, delayMs)
    }

    /** Ferme la caméra et la rouvre : dernier recours quand elle ne répond plus ou refuse tout réglage. */
    private fun restart(u: CamUnit, why: String, delayMs: Long = 2_000) {
        u.generation++; u.turn++; u.opening = false
        runCatching { u.session?.close() }; u.session = null
        runCatching { u.device?.close() }; u.device = null
        u.outs.forEach { it.lastImageNs = System.nanoTime() }
        lost(u, why, delayMs)
    }

    /**
     * Réglage refusé alors que tout marchait avant. Si le service caméra d'Android a redémarré, l'entrée des encodeurs reste branchée sur l'ancien,
     * qui est mort : la caméra ne pourra plus jamais s'en servir (constaté sur Android 11). Avec des encodeurs neufs, la prise reprend. À essayer
     * avant de renoncer à la version légère ; l'aperçu, lui, est un coupable bien plus fréquent, sauf si l'on sait que le service est mort.
     */
    private fun renewEncoders(u: CamUnit, withPreview: Boolean): Boolean {
        if (!u.worked || u.renewed || withPreview && !u.serviceDied) return false
        u.renewed = true; restart(u, "Caméra relancée par le téléphone", 200) // d'abord fermer la caméra : les encodeurs neufs attendent sa réouverture
        u.outs.filter { it.alive }.forEach { encoderLost(it, it.codec) }; return true
    }

    /** Surveillance : une caméra « ouverte » qui n'envoie plus rien ne prévient pas toujours. Sans cela, l'écran dirait « Enregistrement » pour rien. */
    private val watchdog = object : Runnable {
        override fun run() {
            if (!running) return
            val now = System.nanoTime()
            if (now / 1000 - lastSoundUs > MUTE_US) onError("Son interrompu : l'image continue")
            for (u in units) {
                val outs = u.outs.filter { it.alive }
                if (outs.isEmpty() || (u.device == null && !u.opening)) continue // déjà en cours de réparation
                if (now - outs.maxOf { it.lastImageNs } < QUIET_NS) {
                    val busy = outs.filter { now - it.imageNs < 1_000_000_000L }
                    if (busy.isNotEmpty()) { u.quiet = 0; if (now - previewLostNs > 60_000_000_000L) previewLosses = 0 }
                    // Un écran noir ferait croire que rien n'est filmé. Trois fois au plus : si c'est bien l'aperçu que le téléphone refuse, la prise passe avant.
                    if (busy.isNotEmpty() && u.hasPreview && previewLosses <= 3 && now - previewLostNs > 5_000_000_000L) lostPreview?.let { if (it.isValid) setPreview(it) else lostPreview = null }
                    busy.forEach { if (now - it.bornNs > 10_000_000_000L) it.failures = 0 }
                    // Un encodeur muet pendant que l'autre travaille : il est bloqué sans l'avoir dit. En créer un autre ; de moins en moins souvent, car
                    // chaque relance coupe aussi l'autre version un instant.
                    if (busy.isNotEmpty()) outs.firstOrNull { it !in busy && now - it.lastImageNs > QUIET_NS * (1 + minOf(it.failures, 5)) }?.let { encoderLost(it, it.codec) }
                    continue
                }
                // Deuxième silence de suite : le blocage vient peut-être des encodeurs.
                if (u.device != null && ++u.quiet >= 2) { u.quiet = 0; outs.forEach { o -> encoderLost(o, o.codec) } }
                restart(u, "La caméra n'envoie plus d'images")
            }
            camHandler.postDelayed(this, 2_000)
        }
    }

    private fun startDrain(o: VideoOut) {
        val codec = o.codec
        o.lastImageNs = System.nanoTime(); o.bornNs = o.lastImageNs
        o.drainer = thread(name = "drain-${o.name}") {
            drain(codec, o, listOf(o.muxer))
            if (running && o in allOuts && o.codec === codec && o.alive) { // pas [alive] : la surveillance l'a déjà remplacé et compte cet échec
                if (System.nanoTime() - o.bornNs > 10_000_000_000L) o.failures = 0
                camHandler.postDelayed({ encoderLost(o, codec) }, if (o.failures == 0) 0 else 2_000)
            }
        }
    }

    /**
     * Encodeur perdu en pleine prise (repris par Android pour une autre app, service vidéo redémarré) : en créer un autre et continuer
     * dans un nouveau morceau. La version légère est abandonnée après trois échecs ; la pleine qualité est réessayée sans fin.
     */
    private fun encoderLost(o: VideoOut, dead: MediaCodec) {
        val u: CamUnit
        synchronized(this) { // jamais pendant stop()
            if (!running || o !in allOuts || o.codec !== dead) return
            u = units.firstOrNull { o in it.outs } ?: return
            if (o.alive) {
                o.alive = false; u.interrupted = true
                onError("Encodeur vidéo repris par le téléphone : relance automatique…")
                u.generation++; runCatching { u.session?.close() }; u.session = null
                o.muxer.encoderLost()
                val s = o.surface; quickly { runCatching { dead.release() }; s.release() }
            }
            o.failures++
            runCatching { startEncoder(o.mime, o.size, o.bitsPerPixel) }.onSuccess { (c, s) -> o.codec = c; o.surface = s; o.alive = true; startDrain(o) }
                .onFailure { e ->
                    Log.w("Temoin", "encodeur ${o.name}", e)
                    if (o === light && o.failures >= 3) dropLight(u) else camHandler.postDelayed({ encoderLost(o, dead) }, 2_000)
                }
            if (o === light && o.failures > 3) dropLight(u)
        }
        configure(u)
    }

    private fun requestKeyFrame(o: VideoOut) =
        runCatching { o.codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }

    /** Branche ou débranche l'aperçu à l'écran sans interrompre le fichier en cours. */
    fun setPreview(surface: Surface?) {
        camHandler.post {
            if (previewSurface === surface) return@post // même surface : rien à reconfigurer
            previewSurface = surface; lostPreview = null
            units.filter { it.hasPreview && it.device != null }.forEach { configure(it) }
        }
    }

    private fun dropPreview(u: CamUnit) { lostPreview = previewSurface; previewLostNs = System.nanoTime(); previewLosses++; previewSurface = null; configure(u) }

    /** (Re)crée la session de la caméra. Une surface devenue invalide fait échouer Android de plusieurs façons : jamais de plantage, d'abord un essai sans l'aperçu. */
    private fun configure(u: CamUnit) {
        val gen = ++u.generation
        runCatching { createSession(u, gen) }.onFailure {
            Log.w("Temoin", "session caméra", it)
            if (gen != u.generation || u.closing || !running) return
            if (renewEncoders(u, u.hasPreview && previewSurface != null)) return
            if (u.hasPreview && previewSurface != null) dropPreview(u) else restart(u, "Session caméra refusée (${it.message})")
        }
    }

    private fun createSession(u: CamUnit, gen: Int) {
        val d = u.device ?: return
        val outs = u.outs.filter { it.alive }
        if (outs.isEmpty()) return
        runCatching { u.session?.close() }
        u.session = null
        val preview = previewSurface?.takeIf { u.hasPreview && it.isValid }
        val targets = outs.map { it.surface } + listOfNotNull(preview)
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
                    u.session = s; u.worked = true; u.renewed = false; u.serviceDied = false
                    runCatching {
                        val req = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            targets.forEach { addTarget(it) }
                            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(30, 30))
                            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                        }.build()
                        s.setRepeatingRequest(req, null, camHandler)
                        outs.forEach { o -> requestKeyFrame(o) } // reprise nette après une reconnexion
                        if (u.interrupted) { u.interrupted = false; onError(null) }
                    }.onFailure { if (gen == u.generation && !u.closing) restart(u, "Impossible de démarrer la capture (${it.message})") }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (gen != u.generation) return
                    // Replis successifs : sans aperçu, puis sans version légère, puis (double caméra) sans caméra avant.
                    when {
                        renewEncoders(u, preview != null) -> {}
                        preview != null -> dropPreview(u)
                        light != null && outs.contains(light) -> { dropLight(u); configure(u) }
                        dual && !u.hasPreview -> dropFront("Le téléphone refuse les deux caméras en même temps : la caméra arrière continue seule")
                        else -> restart(u, "Configuration caméra refusée")
                    }
                }
            })
        d.createCaptureSession(cfg)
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
        val ok = u.outs.all { o -> sizes(id).any { it == o.size } }
        if (!ok) { onError("L'autre caméra ne gère pas cette résolution : bascule impossible"); return@post }
        u.generation++ // invalide les réponses de l'ancienne session
        runCatching { u.session?.close() }; u.session = null
        runCatching { u.device?.close() }; u.device = null
        u.camId = id; u.facing = want
        val t = nowUs()
        u.outs.forEach { o -> o.muxer.changeOrientation(orientationFor(id), t); requestKeyFrame(o) }
        runCatching { open(u) }.onFailure { lost(u, "Caméra occupée") }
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
        thread { stopOut(l); l.onEnded() }
    }

    private fun stopOut(o: VideoOut) {
        quickly { o.codec.signalEndOfInputStream() }
        o.drainer?.join(LAST_FRAMES_MS)
        quickly { runCatching { o.codec.stop() }; runCatching { o.codec.release() }; o.surface.release() }
        val p = o.muxer.finish()
        synchronized(frontParts) { frontParts += p }
    }

    /** Parties du fichier complet des sorties arrêtées en cours de prise (caméra avant coupée). */
    private val frontParts = mutableListOf<File>()

    private fun makeOut(name: String, mime: String, size: Size, bitsPerPixel: Double, t: Target, orientation: Int, audio: Boolean): VideoOut {
        val (enc, surface) = startEncoder(mime, size, bitsPerPixel)
        val muxer = SegmentMuxer(t.dir, segmentSeconds * 1_000_000L, orientation, audio, t.whole,
            reserveBytes = if (name == "legere") RESERVE_LIGHT else RESERVE_FULL, onProblem = { onError(it) }, onClosed = t.onSegment)
        return VideoOut(name, mime, size, bitsPerPixel, muxer, t.onEnded, enc, surface)
    }

    private fun startEncoder(mime: String, size: Size, bitsPerPixel: Double): Pair<MediaCodec, Surface> {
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
            return enc to surface
        } catch (e: Exception) { enc.release(); throw e }
    }

    @SuppressLint("MissingPermission")
    private fun startAudio() {
        val rate = 48_000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // Blocs d'un dixième de seconde : chacun coûte plusieurs échanges avec un service d'Android, et trop de petits blocs saturent un téléphone lent.
        val block = maxOf(minBuf, rate * 2 / 10)
        fun open(bytes: Int): AudioRecord? = runCatching {
            AudioRecord(MediaRecorder.AudioSource.CAMCORDER, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bytes)
        }.getOrNull()?.let { r -> if (r.state == AudioRecord.STATE_INITIALIZED) r else { r.release(); null } }
        // Une seconde de réserve : un téléphone chargé peut figer l'app une demi-seconde sans qu'aucun mot ne soit perdu.
        fun mic() = open(maxOf(minBuf * 4, rate * 2)) ?: open(minBuf * 4)
        val rec = mic() ?: run { noAudio(); return }
        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(minBuf * 4, block))
        }
        fun encoder(): MediaCodec {
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            try { c.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); c.start(); return c } catch (e: Exception) { c.release(); throw e }
        }
        val first = try { encoder() } catch (e: Exception) { rec.release(); noAudio(); return }
        audioRecord = rec; lastSoundUs = nowUs()
        runCatching { rec.startRecording() }
        fun clock(startUs: Long) = SoundClock(rate, (audioRecord?.bufferSizeInFrames ?: 0).coerceAtLeast(minBuf * 2) * 1_000_000L / rate, startUs)
        fun feed(aenc: MediaCodec) {
            var clock = clock(nowUs()); var refused = 0; var slowestUs = 0L; var tRead = 0L; var tDeq = 0L; var tQueue = 0L; var nb = 0; val t0 = nowUs(); var said = 0L
            val tmp = ByteArray(block)
            fun give(n: Int, waitedUs: Long, waitUs: Long) {
                val pts = clock.stamp(n / 2, nowUs(), waitedUs) // avance même si ce bloc est perdu : un trou plutôt qu'un décalage du son
                var done = 0
                while (done < n) { // un encodeur peut n'accepter qu'une partie du bloc à la fois
                    val t = nowUs(); val idx = aenc.dequeueInputBuffer(waitUs) // échoue si l'encodeur du son a été perdu : il est alors remplacé
                    tDeq += nowUs() - t; slowestUs = maxOf(slowestUs, nowUs() - t); if (idx < 0) { refused++; return }
                    val at = pts + done / 2 * 1_000_000L / rate
                    val ib = aenc.getInputBuffer(idx); val len = minOf(n - done, ib?.capacity() ?: 0) and -2
                    if (ib == null || len == 0) { aenc.queueInputBuffer(idx, 0, 0, at, 0); return }
                    ib.clear(); ib.put(tmp, done, len)
                    val q = nowUs(); aenc.queueInputBuffer(idx, 0, len, at, 0); tQueue += nowUs() - q
                    done += len
                }
                if (nowUs() - said > 10_000_000) { said = nowUs(); Log.i("Temoin", "mesure : ${(said - t0) / 1000000} s, $nb blocs, lecture ${tRead / 1000} ms, attente encodeur ${tDeq / 1000}, depot ${tQueue / 1000} ; $clock ; vidage : $drainFigures") }
            }
            while (running) {
                val asked = nowUs()
                val n = audioRecord?.read(tmp, 0, tmp.size) ?: -1
                if (n <= 0) {
                    // Micro perdu (repris par le système, périphérique débranché) : en rouvrir un, à l'heure juste. L'image, elle, continue.
                    if (!running) break
                    runCatching { audioRecord?.release() }; audioRecord = null
                    Thread.sleep(500)
                    if (running) audioRecord = mic()?.also { r -> runCatching { r.startRecording() } }
                    clock = clock(maxOf(nowUs(), clock.endUs))
                    continue
                }
                tRead += nowUs() - asked; nb++
                if (nowUs() - lastSoundUs > MUTE_US) onError(null)
                lastSoundUs = nowUs()
                give(n, nowUs() - asked, 500_000) // le micro garde plus que cela en réserve : mieux vaut attendre un encodeur chargé que perdre du son
            }
            // Arrêt : le micro garde encore les derniers instants en réserve (jusqu'à une seconde sur un téléphone chargé). Ils comptent aussi.
            val limit = nowUs() + 2_000_000
            while (nowUs() < limit) { val n = audioRecord?.read(tmp, 0, tmp.size, AudioRecord.READ_NON_BLOCKING) ?: 0; if (n <= 0) break; give(n, 0, 200_000) }
            Log.i("Temoin", "son : $clock, $refused blocs refusés par l'encodeur (attente la plus longue ${slowestUs / 1000} ms), réserve ${audioRecord?.bufferSizeInFrames} images, bloc ${tmp.size / 2}")
            val idx = aenc.dequeueInputBuffer(50_000)
            if (idx >= 0) aenc.queueInputBuffer(idx, 0, 0, clock.endUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        val muxers = allOuts.map { it.muxer } // son partagé par toutes les sorties (arrière, avant, légère)
        // Une panne du son ne doit jamais arrêter l'app : l'image compte plus. L'encodeur du son est remplacé s'il est perdu.
        // Prioritaires : sur un téléphone surchargé, une image en moins se voit à peine, un mot en moins s'entend.
        fun urgent() = runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
        audioThreads += thread(name = "audio-feed") {
            urgent()
            val writer = java.util.concurrent.Executors.newSingleThreadExecutor { job -> Thread({ urgent(); job.run() }, "audio-write").apply { isDaemon = true } }
            var next: MediaCodec? = first
            while (next != null) {
                val aenc: MediaCodec = next
                val drainer = thread(name = "audio-drain") { urgent(); drain(aenc, null, muxers, writer) }
                runCatching { feed(aenc) }.onFailure { if (running) { Log.w("Temoin", "son", it); onError("Son interrompu : reprise automatique, l'image continue") } }
                drainer.join(LAST_FRAMES_MS)
                runCatching { aenc.stop() }; runCatching { aenc.release() }
                next = null
                while (running && next == null) { Thread.sleep(1_000); next = runCatching { encoder() }.getOrNull() }
                if (next != null && running) onError(null)
            }
            writer.shutdown(); writer.awaitTermination(LAST_FRAMES_MS, java.util.concurrent.TimeUnit.MILLISECONDS) // stop() attend ce fil avant de fermer les fichiers
        }
    }

    /** Les images arrivent dans l'encodeur en CLOCK_MONOTONIC : le son doit être horodaté sur la même horloge. */
    private fun noAudio() {
        allOuts.forEach { it.muxer.disableAudio() }
        onError("Micro indisponible : vidéo sans son")
    }

    private var dDeq = 0L; private var dWrite = 0L; private var dN = 0
    private val drainFigures get() = "$dN trames, attente ${dDeq / 1000} ms, ecriture ${dWrite / 1000} ms"
    private fun nowUs() = System.nanoTime() / 1000

    /** Dernier bloc reçu du micro. Sans micro du tout, l'utilisateur est déjà prévenu : pas de surveillance. */
    @Volatile private var lastSoundUs = Long.MAX_VALUE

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

    /** Vide un encodeur (image si [video] est donné, son sinon). Ne laisse sortir aucune erreur : elle fermerait l'app en pleine prise. */
    private fun drain(codec: MediaCodec, video: VideoOut?, target: List<SegmentMuxer>, writer: java.util.concurrent.Executor? = null) {
        // L'encodeur peut être arrêté à tout instant par un autre fil : chacun de ses appels peut alors échouer.
        try { drainLoop(codec, video, target, writer) } catch (e: Exception) { Log.w("Temoin", "encodeur ${video?.name ?: "son"}", e) }
    }

    private fun drainLoop(codec: MediaCodec, video: VideoOut?, target: List<SegmentMuxer>, writer: java.util.concurrent.Executor?) {
        val info = MediaCodec.BufferInfo()
        var askedUs = 0L
        var idle = 0
        while (true) {
            val z0 = nowUs(); val idx = codec.dequeueOutputBuffer(info, 10_000); if (video == null) dDeq += nowUs() - z0
            idle = if (idx >= 0 || running) 0 else idle + 1
            if (idle > 100) break // à l'arrêt, plus rien depuis 1 s : tout est écrit
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    target.forEach { m -> if (video != null) m.setVideoFormat(codec.outputFormat) else m.setAudioFormat(codec.outputFormat) }
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        if (video != null) { video.lastImageNs = System.nanoTime(); video.imageNs = video.lastImageNs; info.presentationTimeUs = onAudioClock(video.name, info.presentationTimeUs) }
                        val z = nowUs(); if (video == null) dN++
                        if (video == null && writer != null) {
                            // Écrit par un autre fil : fermer un morceau ou attendre le disque ne doit pas retenir l'encodeur du son, donc le micro.
                            val sound = ByteArray(info.size); buf.position(info.offset); buf.get(sound)
                            val at = MediaCodec.BufferInfo().apply { set(0, sound.size, info.presentationTimeUs, info.flags) }
                            writer.execute { for (m in target) runCatching { m.writeAudio(java.nio.ByteBuffer.wrap(sound), at) }.onFailure { Log.e("Temoin", "mux", it) } }
                        } else for (m in target) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            runCatching { if (video != null) m.writeVideo(buf, info) else m.writeAudio(buf, info) }
                                .onFailure { Log.e("Temoin", "mux", it) }
                        }
                        if (video == null) dWrite += nowUs() - z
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

    /**
     * Appel à Android qui peut ne jamais revenir, quand le service du son, de la vidéo ou de la caméra est mort (constaté sur Android 11 : la prise ne
     * se terminait jamais). Au-delà de [ms], continuer sans lui.
     */
    private fun quickly(ms: Long = 2_000, block: () -> Unit) {
        val t = thread(isDaemon = true, name = "fermeture") { runCatching(block) }
        t.join(ms); if (t.isAlive) Log.w("Temoin", "un service d'Android ne répond plus : fermeture sans l'attendre")
    }

    /** Arrête tout ; renvoie les parties valides des fichiers complets (toutes caméras). */
    private var stopped = false

    @Synchronized
    fun stop(): List<File> {
        if (stopped) return emptyList()
        stopped = true
        running = false
        units.forEach { u -> u.closing = true; quickly { runCatching { u.session?.stopRepeating(); u.session?.close() }; u.device?.close() } }
        allOuts.forEach { quickly { it.codec.signalEndOfInputStream() } }
        val mic = audioRecord; quickly { mic?.stop() } // libère le fil du son s'il attend le micro
        // Les fils de vidage s'arrêtent d'eux-mêmes une fois la dernière image et le dernier son écrits.
        val limit = System.nanoTime() + LAST_FRAMES_MS * 1_000_000
        (allOuts.mapNotNull { it.drainer } + audioThreads).forEach { it.join(((limit - System.nanoTime()) / 1_000_000).coerceAtLeast(1)) }
        quickly { mic?.release(); if (audioRecord !== mic) audioRecord?.release() }
        allOuts.forEach { o -> quickly { runCatching { o.codec.stop() }; runCatching { o.codec.release() }; o.surface.release() } }
        val parts = allOuts.flatMap { it.muxer.finish() } + synchronized(frontParts) { frontParts.toList() }
        units.clear(); allOuts.clear(); light = null; audioRecord = null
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
