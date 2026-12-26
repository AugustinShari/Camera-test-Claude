package org.temoin.capture

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import org.temoin.contrat.Journal
import org.temoin.media.MuxProblem
import org.temoin.media.Origin
import org.temoin.media.Piece
import org.temoin.media.SegmentMuxer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Incident en cours de prise. L'écran choisit ses mots d'après cette liste, jamais d'après un message. */
enum class Problem { CAMERA_LOST, ENCODER_LOST, SOUND_LOST, NO_SOUND, STORAGE_FULL, PIECE_LOST }

/**
 * Caméra, micro et encodeurs réunis : montre l'image à l'écran, et l'enregistre entre [start] et [stop].
 * Écran éteint, l'enregistrement continue ; hors enregistrement, écran éteint veut dire caméra fermée.
 */
class Recorder(private val context: Context, private val journal: Journal, private val listener: Listener) {
    interface Listener {
        /** La première image est enregistrée : c'est seulement là que l'on filme. */
        fun onFirstImage()
        /** Incident, ou null quand il est réparé. */
        fun onProblem(problem: Problem?)
    }

    private class Take(
        val camera: CameraInfo, val muxer: SegmentMuxer, val clock: CameraClock, val frames: FrameCount,
    ) {
        @Volatile var encoder: VideoEncoder? = null
        var sound: Sound? = null
        @Volatile var running = true
        @Volatile var filmed = false
        var replacements = 0
        @Volatile var light: LightCopy? = null

        fun about() = "$frames ; copie légère : ${light ?: "aucune"} ; son : ${sound ?: "aucun"}"
    }

    private val thread = HandlerThread("caméra").apply { start() }
    private val handler = Handler(thread.looper)
    private val link = CameraLink(context, handler, journal, LinkEvents())
    private var screenCamera: CameraInfo? = null
    private val screen = ScreenSlot<Surface>()
    private var visible = false
    @Volatile private var take: Take? = null

    /** Heure de la dernière liaison : un silence d'avant ne dit rien de l'état des encodeurs. */
    @Volatile private var linkedNs = 0L

    /** Montre [camera] sur [surface]. Pendant une prise, sa caméra ne change pas. */
    fun show(camera: CameraInfo, surface: Surface) {
        handler.post {
            screenCamera = camera
            screen.arrive(surface)
            aim()
        }
    }

    /** [surface] n'existe plus. */
    fun hide(surface: Surface) {
        handler.post { if (screen.leave(surface)) aim() }
    }

    /**
     * Écran éteint ou application quittée : hors prise, la caméra est fermée même si la surface existe encore, ce qui
     * est le cas sur Samsung téléphone verrouillé. Pendant une prise rien ne change : la relier perdrait des images.
     */
    fun visible(on: Boolean) {
        handler.post {
            visible = on
            aim()
        }
    }

    private fun aim() {
        val t = take
        val surface = screen.current
        if (t == null || !t.running) return link.aim(screenCamera, surface?.takeIf { visible }, null)
        val screen = surface?.takeIf { screenCamera?.id == t.camera.id }
        link.aim(t.camera, screen, t.encoder?.surface, t.light?.surface)
    }

    /**
     * Commence la prise. [device] : façon dont le téléphone est tenu, en degrés ; la vidéo garde ce sens jusqu'au bout.
     * Ne pas appeler sur le fil de l'écran. En cas d'échec, tout est libéré avant de lever l'erreur.
     */
    @Synchronized
    fun start(
        camera: CameraInfo, device: Int, pieces: File, withSound: Boolean, light: LightOutput?,
        onPiece: (Piece) -> Unit,
    ) {
        check(take == null) { "une prise est déjà en cours" }
        val rotation = Rotation.forVideo(camera.sensor, device, camera.facing == Facing.FRONT)
        journal.note("prise", "caméra $camera, téléphone tenu à $device°, " +
            "rotation de la vidéo $rotation°, son $withSound")
        val origin = Origin()
        val muxer = SegmentMuxer(pieces, PIECE_US, rotation, withSound, journal, ::onMuxProblem, origin, onPiece)
        val t = Take(camera, muxer, CameraClock(journal), FrameCount())
        take = t
        try {
            t.encoder = encoder(t)
            val small = light?.let {
                SegmentMuxer(it.folder, PIECE_US, rotation, withSound, LightJournal(journal), {}, origin) { piece ->
                    t.light?.advanced()
                    it.onPiece(piece)
                }
            }
            if (small != null) startLight(t, small, light.onEnd)
            if (withSound) startSound(t, small?.takeIf { t.light != null }) else listener.onProblem(Problem.NO_SOUND)
            handler.post { aim() }
            handler.removeCallbacks(watch) // celui d'une prise tout juste terminée
            handler.postDelayed(watch, 2_000)
        } catch (e: Exception) {
            stop()
            throw e
        }
    }

    /** Sans copie légère, la prise se fait quand même : tout partira en haute qualité. */
    private fun startLight(t: Take, muxer: SegmentMuxer, onEnd: () -> Unit) = try {
        val size = checkNotNull(t.camera.lightSize) { "aucune petite image sur cette caméra" }
        t.light = LightCopy(size, muxer, t.clock, LightJournal(journal), onEnd) {
            handler.post { dropLight(t, "encodeur perdu") }
        }
    } catch (e: Exception) {
        journal.note("copie légère", "impossible", e)
        onEnd()
    }

    private fun dropLight(t: Take, why: String, relink: Boolean = true) {
        val l = t.light?.takeIf { t.running } ?: return
        journal.note("copie légère", "abandonnée ($why) : la haute qualité partira à sa place")
        t.light = null
        if (relink) aim()
        // Ailleurs : fermer un encodeur bloqué prend jusqu'à deux secondes, et la vraie vidéo attend ce fil.
        thread(name = "fin de la copie légère") { l.abandon() }
    }

    private fun startSound(t: Take, light: SegmentMuxer?) {
        val s = Sound(listOfNotNull(t.muxer, light), journal) { trouble ->
            listener.onProblem(if (trouble) Problem.SOUND_LOST else null)
        }
        if (s.start()) t.sound = s else {
            t.muxer.disableAudio()
            light?.disableAudio()
            listener.onProblem(Problem.NO_SOUND)
        }
    }

    private fun encoder(t: Take): VideoEncoder {
        var first = true
        return VideoEncoder(t.camera.size, t.muxer, t.clock, t.frames, journal, onImage = {
            if (first && t.filmed) listener.onProblem(null) // un encodeur neuf a pris la suite : incident réparé
            if (!t.filmed) {
                t.filmed = true
                listener.onFirstImage()
            }
            first = false
        }, onDead = { dead -> handler.post { replace(t, dead) } })
    }

    /** Arrête la prise et ferme tous les morceaux. L'image reste à l'écran. Renvoie un résumé pour le diagnostic. */
    @Synchronized
    fun stop(): String {
        val t = take ?: return "aucune prise"
        catchUp(t)
        t.running = false
        val unplugged = CountDownLatch(1)
        handler.post {
            aim() // débrancher l'encodeur avant de le fermer
            unplugged.countDown()
        }
        if (!unplugged.await(4, TimeUnit.SECONDS)) journal.note("caméra", "toujours occupée à l'arrêt")
        t.encoder?.finish(LAST_IMAGES_MS)
        t.sound?.stop(LAST_IMAGES_MS)
        t.muxer.finish() // la vraie vidéo d'abord : une copie légère bloquée ne la retient pas
        t.light?.finish(LAST_IMAGES_MS)
        t.light?.close()
        take = null
        return "${t.about()} ; encodeur remplacé ${t.replacements} fois"
    }

    /**
     * La vidéo s'arrête à l'instant de l'appui, image et son ensemble. L'image met plus longtemps à être encodée :
     * on l'attend, sinon la fin ne serait que du son sur une image figée.
     */
    private fun catchUp(t: Take) {
        val end = CameraClock.nowUs()
        t.sound?.end()
        t.muxer.endAt(end)
        t.light?.endAt(end)
        if (!t.filmed) return
        while (t.frames.lastUs < end && CameraClock.nowUs() - end < CATCH_UP_US) Thread.sleep(20)
        journal.note("prise", "image arrêtée ${(t.frames.lastUs - end) / 1000} ms après le son")
    }

    /** Où en est la prise : images et son reçus, pour le relevé régulier du diagnostic. */
    fun progress(): String = take?.about() ?: "aucune prise"

    /** Encodeur perdu ou bloqué : un neuf prend la suite, dans un nouveau morceau. Réessayé tant que la prise dure. */
    private fun replace(t: Take, dead: VideoEncoder?) {
        if (!t.running || t.encoder !== dead) return
        journal.note("encodeur", "remplacement n° ${t.replacements + 1}")
        listener.onProblem(Problem.ENCODER_LOST)
        t.encoder = null
        t.replacements++
        aim()
        dead?.abandon()
        t.muxer.encoderLost()
        renew(t)
    }

    private fun renew(t: Take) {
        if (!t.running || t.encoder != null) return
        try {
            val fresh = encoder(t)
            t.encoder = fresh
            if (!t.running) fresh.abandon() else aim()
        } catch (e: Exception) {
            journal.note("encodeur", "toujours refusé", e)
            handler.postDelayed({ renew(t) }, 2_000)
        }
    }

    private val watch = object : Runnable {
        private var mute = false

        override fun run() {
            val t = take?.takeIf { it.running } ?: return
            val silent = t.sound?.silent() == true
            if (silent && !mute) {
                journal.note("son", "plus rien du micro")
                listener.onProblem(Problem.SOUND_LOST)
            }
            mute = silent
            // La caméra travaille mais rien ne sort de l'encodeur : il est bloqué sans l'avoir dit.
            val e = t.encoder
            val patience = BLOCKED_NS * (1 + minOf(t.replacements, 5))
            if (e != null && link.flowing && System.nanoTime() - maxOf(e.lastImageNs, linkedNs) > patience) {
                replace(t, e)
            }
            if (link.flowing && t.light?.stuck(linkedNs) == true) dropLight(t, "elle n'avance plus")
            handler.postDelayed(this, 2_000)
        }
    }

    private fun onMuxProblem(p: MuxProblem) =
        listener.onProblem(if (p == MuxProblem.STORAGE_FULL) Problem.STORAGE_FULL else Problem.PIECE_LOST)

    private inner class LinkEvents : CameraLink.Listener {
        override fun onLost() { if (take?.running == true) listener.onProblem(Problem.CAMERA_LOST) }
        override fun onBack() { if (take?.running == true) listener.onProblem(null) }
        override fun onLinked() {
            linkedNs = System.nanoTime()
            take?.encoder?.requestKeyFrame()
            take?.light?.requestKeyFrame()
        }
        override fun onLightRefused() { take?.let { dropLight(it, "refusée par la caméra") } }
        override fun onEncoderStale() {
            take?.let {
                dropLight(it, "le service caméra a redémarré", relink = false)
                replace(it, it.encoder)
            }
        }
    }

    private companion object {
        const val PIECE_US = 2_000_000L
        /** Attente des dernières images à l'arrêt : un téléphone chargé a du retard d'encodage. */
        const val LAST_IMAGES_MS = 3_000L
        /** Au-delà, la caméra ou l'encodeur ne répond plus : ne pas retenir la fin de la prise. */
        const val CATCH_UP_US = 2_000_000L
        const val BLOCKED_NS = 8_000_000_000L
    }
}
