package org.temoin.capture

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.view.Surface
import org.temoin.contrat.Journal
import java.util.concurrent.Executor

/**
 * Tient la caméra ouverte vers les images demandées (écran, encodeur) et la rouvre tant qu'il le faut. Jamais une
 * troisième : le S25 Ultra l'accepte, puis ne donne plus rien du tout (essai réel du 27/12/2026).
 * Tout se passe sur le fil de [handler] : aucun verrou.
 */
internal class CameraLink(
    context: Context,
    private val handler: Handler,
    private val journal: Journal,
    private val listener: Listener,
) {
    interface Listener {
        /** La caméra ne donne plus d'images ; elle est rouverte jusqu'à ce que [onBack] soit appelé. */
        fun onLost()
        fun onBack()
        /** Une nouvelle liaison commence : l'encodeur doit repartir d'une image clé. */
        fun onLinked()
        /** Le service caméra d'Android a redémarré : l'encodeur reste branché sur l'ancien, il en faut un neuf. */
        fun onEncoderStale()
    }

    private val manager = context.getSystemService(CameraManager::class.java)
    private val executor = Executor { handler.post(it) }
    private var camera: CameraInfo? = null
    private var preview: Surface? = null
    private var encoder: Surface? = null

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var openingId: String? = null
    private var lastRefusal: String? = null

    /** Numéros de la dernière ouverture et de la dernière liaison : les réponses plus anciennes sont ignorées. */
    private var turn = 0
    private var generation = 0
    private var lost = false
    private var worked = false
    private var serviceDied = false
    private var renewed = false

    /** L'écran a été retiré pour sauver la prise ; remis au bout de 5 s, trois fois au plus. */
    private var previewRefusals = 0
    private var previewRefusedNs = 0L
    private var lastFrameNs = 0L

    /** Images promises, ratées ou perdues depuis la dernière liaison : si rien n'est filmé, dit où chercher. */
    @Volatile private var promised = 0
    @Volatile private var failed = 0
    @Volatile private var dropped = 0
    val said get() = "$promised images annoncées, $failed ratées, $dropped perdues"

    /** Vrai si la caméra envoie des images en ce moment. */
    val flowing get() = session != null && System.nanoTime() - lastFrameNs < 1_000_000_000L

    /** Ce que l'on veut maintenant. Sans écran ni encodeur, la caméra est fermée. */
    fun aim(camera: CameraInfo?, preview: Surface?, encoder: Surface?) {
        val same = camera?.id == this.camera?.id && preview === this.preview && encoder === this.encoder
        if (same && (device != null || openingId != null)) return
        if (preview !== this.preview) previewRefusals = 0
        this.camera = camera
        this.preview = preview
        this.encoder = encoder
        handler.removeCallbacksAndMessages(RETRY)
        if (camera == null || preview == null && encoder == null) close() else reach(camera)
        handler.removeCallbacks(watch)
        handler.postDelayed(watch, 2_000)
    }

    private fun reach(camera: CameraInfo) {
        when {
            device?.id == camera.id -> link()
            openingId == camera.id -> Unit // la liaison se fera à l'ouverture, avec les dernières demandes
            else -> {
                close()
                open(camera)
            }
        }
    }

    @SuppressLint("MissingPermission") // l'écran ne demande d'images qu'une fois la caméra autorisée
    private fun open(camera: CameraInfo) {
        val mine = ++turn
        openingId = camera.id
        lastFrameNs = System.nanoTime()
        try {
            manager.openCamera(camera.id, executor, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (mine != turn) return d.close()
                    openingId = null
                    device = d
                    link()
                }

                override fun onDisconnected(d: CameraDevice) = gone(d, "caméra prise par une autre application")

                override fun onError(d: CameraDevice, error: Int) {
                    if (error == ERROR_CAMERA_SERVICE && mine == turn) {
                        serviceDied = true
                        renewed = false
                    }
                    gone(d, "erreur caméra $error")
                }

                private fun gone(d: CameraDevice, why: String) {
                    d.close()
                    if (mine == turn) restart(why)
                }
            })
        } catch (e: Exception) { // caméra occupée, coupée dans les réglages d'Android, pas encore revenue
            // La même erreur revient toutes les 2 s : une seule trace complète suffit.
            journal.note("caméra", "ouverture refusée : ${e.message}", e.takeIf { it.message != lastRefusal })
            lastRefusal = e.message
            restart("ouverture refusée")
        }
    }

    private fun close() {
        turn++
        generation++
        openingId = null
        session = null
        val d = device ?: return
        device = null
        bounded(journal, "caméra") { d.close() }
    }

    /** Ferme tout et recommence plus tard. */
    private fun restart(why: String, delayMs: Long = 2_000) {
        journal.note("caméra", "$why : nouvel essai dans $delayMs ms")
        close()
        if (!lost) {
            lost = true
            listener.onLost()
        }
        handler.removeCallbacksAndMessages(RETRY)
        handler.postDelayed({
            val c = camera
            if (c != null && (preview != null || encoder != null) && device == null) reach(c)
        }, RETRY, delayMs)
    }

    private fun link() {
        val mine = ++generation
        session = null
        val d = device ?: return
        val c = camera ?: return
        val screen = preview?.takeIf { it.isValid && previewAllowed() }
        val targets = listOfNotNull(encoder?.takeIf { it.isValid }, screen)
        if (targets.isEmpty()) return // l'écran ou l'encodeur suivant arrive
        lastFrameNs = System.nanoTime()
        promised = 0
        failed = 0
        dropped = 0
        try {
            val outputs = targets.map { t ->
                OutputConfiguration(t).apply {
                    // Même base de temps que le son, dite clairement depuis Android 13.
                    if (Build.VERSION.SDK_INT >= 33 && t === encoder) {
                        timestampBase = OutputConfiguration.TIMESTAMP_BASE_MONOTONIC
                    }
                }
            }
            d.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (mine != generation) return // une autre liaison l'a déjà remplacée
                        session = s
                        run(s, c, targets)
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        if (mine == generation) refused(screen != null, null)
                    }
                }))
        } catch (e: Exception) { // une surface tout juste détruite fait échouer Android de plusieurs façons
            if (mine == generation) refused(screen != null, e)
        }
    }

    private fun run(s: CameraCaptureSession, c: CameraInfo, targets: List<Surface>) {
        try {
            val request = s.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                targets.forEach { addTarget(it) }
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, c.rate)
                set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
            }.build()
            s.setRepeatingRequest(request, frames, handler)
            listener.onLinked()
            val (screen, video) = listOf(preview, encoder).map { it in targets }
            journal.note("caméra", "liée : écran $screen, vidéo $video")
        } catch (e: Exception) {
            journal.note("caméra", "démarrage refusé", e)
            restart("démarrage refusé")
        }
    }

    private val frames = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frame: Long) {
            if (s !== session) return
            lastFrameNs = System.nanoTime()
            promised++
            if (encoder != null) worked = true
            serviceDied = false
            renewed = false
            if (lost) {
                lost = false
                listener.onBack()
            }
        }

        override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
            if (s === session) failed++
        }

        override fun onCaptureBufferLost(s: CameraCaptureSession, r: CaptureRequest, target: Surface, frame: Long) {
            if (s === session) dropped++
        }
    }

    /** Réglage refusé. Du coupable le plus fréquent au plus rare : l'écran, l'encodeur, la caméra. */
    private fun refused(withScreen: Boolean, error: Exception?) {
        journal.note("caméra", "réglage refusé, écran $withScreen, service mort $serviceDied", error)
        when {
            encoder != null && worked && !renewed && (serviceDied || !withScreen) -> {
                renewed = true
                restart("encodeur à renouveler", 200)
                listener.onEncoderStale()
            }
            withScreen && encoder != null -> {
                previewRefusals++
                previewRefusedNs = System.nanoTime()
                link()
            }
            else -> restart("réglage refusé")
        }
    }

    private fun previewAllowed() = encoder == null || previewRefusals == 0 ||
        previewRefusals <= 3 && System.nanoTime() - previewRefusedNs > 5_000_000_000L

    /** Une caméra « ouverte » qui n'envoie plus rien ne prévient pas toujours. */
    private val watch = object : Runnable {
        private var screenBack = 0L

        override fun run() {
            if (preview == null && encoder == null) return
            val silent = System.nanoTime() - lastFrameNs
            if (silent > SILENCE_NS && (device != null || openingId != null)) {
                restart("plus aucune image depuis ${silent / 1_000_000} ms")
            } else if (flowing && previewRefusals in 1..3 && previewAllowed() && screenBack != previewRefusedNs) {
                screenBack = previewRefusedNs
                link() // un écran noir ferait croire que rien n'est filmé
            }
            handler.removeCallbacks(this) // une nouvelle demande l'a peut-être déjà relancé
            handler.postDelayed(this, 2_000)
        }
    }

    private companion object {
        val RETRY = Any()
        const val SILENCE_NS = 8_000_000_000L
    }
}
