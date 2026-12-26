package org.temoin.capture

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.view.Surface
import org.temoin.contrat.Journal
import java.util.concurrent.Executor

/**
 * Tient la caméra ouverte vers les images demandées (écran, encodeur) et la rouvre tant qu'il le faut.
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
        /** La caméra ne peut pas donner la copie légère en plus du reste. */
        fun onLightRefused()
        /** Le service caméra d'Android a redémarré : l'encodeur reste branché sur l'ancien, il en faut un neuf. */
        fun onEncoderStale()
    }

    private val manager = context.getSystemService(CameraManager::class.java)
    private val executor = Executor { handler.post(it) }
    private var camera: CameraInfo? = null
    private var preview: Surface? = null
    private var encoder: Surface? = null
    private var light: Surface? = null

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

    /** Ce téléphone ne dit pas s'il sait donner trois images à la fois : au premier refus, la légère est retirée. */
    private var unsure = false

    /** Vrai si la caméra envoie des images en ce moment. */
    val flowing get() = session != null && System.nanoTime() - lastFrameNs < 1_000_000_000L

    /** Ce que l'on veut maintenant. Sans écran ni encodeur, la caméra est fermée. */
    fun aim(camera: CameraInfo?, preview: Surface?, encoder: Surface?, light: Surface? = null) {
        val same = camera?.id == this.camera?.id && preview === this.preview && encoder === this.encoder &&
            light === this.light
        if (same && (device != null || openingId != null)) return
        if (preview !== this.preview) previewRefusals = 0
        this.camera = camera
        this.preview = preview
        this.encoder = encoder
        this.light = light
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
        val small = light?.takeIf { it.isValid && encoder != null }
        val targets = listOfNotNull(encoder?.takeIf { it.isValid }, small, screen)
        if (targets.isEmpty()) return // l'écran ou l'encodeur suivant arrive
        lastFrameNs = System.nanoTime()
        try {
            val outputs = targets.map { t ->
                OutputConfiguration(t).apply {
                    // Même base de temps que le son, dite clairement depuis Android 13.
                    if (Build.VERSION.SDK_INT >= 33 && t !== screen) {
                        timestampBase = OutputConfiguration.TIMESTAMP_BASE_MONOTONIC
                    }
                }
            }
            val wanted = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (mine != generation) return // une autre liaison l'a déjà remplacée
                        session = s
                        run(s, c, targets)
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        if (mine == generation) refused(screen != null, null)
                    }
                })
            // Trois images à la fois, c'est trop pour certains téléphones : le demander évite un écran noir.
            if (small != null && screen != null && !possible(d, wanted)) return listener.onLightRefused()
            d.createCaptureSession(wanted)
        } catch (e: Exception) { // une surface tout juste détruite fait échouer Android de plusieurs façons
            if (mine == generation) refused(screen != null, e)
        }
    }

    /** Un téléphone qui ne sait pas répondre a droit à un essai : le refus éventuel est rattrapé ensuite. */
    private fun possible(d: CameraDevice, wanted: SessionConfiguration) = try {
        d.isSessionConfigurationSupported(wanted)
    } catch (e: UnsupportedOperationException) {
        journal.note("caméra", "ne dit pas ce qu'elle sait faire (${e.javaClass.simpleName})")
        unsure = true
        true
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
            val (screen, video, small) = listOf(preview, encoder, light).map { it in targets }
            journal.note("caméra", "liée : écran $screen, vidéo $video, copie légère $small")
        } catch (e: Exception) {
            journal.note("caméra", "démarrage refusé", e)
            restart("démarrage refusé")
        }
    }

    private val frames = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureStarted(s: CameraCaptureSession, r: CaptureRequest, timestamp: Long, frame: Long) {
            if (s !== session) return
            lastFrameNs = System.nanoTime()
            if (encoder != null) worked = true
            serviceDied = false
            renewed = false
            if (lost) {
                lost = false
                listener.onBack()
            }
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
            // Avec elle, l'écran a déjà été refusé une fois, ou l'est sans être en cause : c'est elle qui est de trop.
            encoder != null && light != null && (!withScreen || unsure || previewRefusals > 0) ->
                listener.onLightRefused()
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
                // Un petit encodeur bloqué arrête les trois images à la fois. Après la fermeture : la caméra figée
                // n'accepterait aucun autre réglage.
                if (light != null) listener.onLightRefused()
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
