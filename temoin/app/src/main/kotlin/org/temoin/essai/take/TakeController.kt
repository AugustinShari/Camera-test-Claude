package org.temoin.essai.take

import android.content.Context
import android.os.SystemClock
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.temoin.capture.CameraInfo
import org.temoin.capture.Cameras
import org.temoin.capture.Facing
import org.temoin.capture.LightOutput
import org.temoin.capture.Problem
import org.temoin.capture.Recorder
import org.temoin.contrat.Names
import org.temoin.essai.diagnostic.Diagnostics
import org.temoin.essai.diagnostic.PhoneFacts
import org.temoin.essai.diagnostic.VideoFacts
import org.temoin.essai.microphoneAllowed
import org.temoin.essai.quick.Buzz
import org.temoin.essai.send.CatchUpJob
import org.temoin.essai.send.Sending
import org.temoin.media.Piece
import java.time.LocalDateTime
import java.util.Collections

/** Mène une prise de bout en bout. L'écran demande et regarde [state] ; il ne touche ni à la caméra ni aux fichiers. */
class TakeController(
    private val context: Context,
    private val diagnostics: Diagnostics,
    private val facts: PhoneFacts,
    val library: Library,
    private val sending: Sending, private val buzz: Buzz,
) : Recorder.Listener {
    private class Current(val name: String, val camera: CameraInfo, val device: Int, val askedAt: Long) {
        val pieces: MutableList<Piece> = Collections.synchronizedList(ArrayList())
        var started = false
        var listing: Listing? = null
        var light: Listing? = null

        suspend fun closeLists() {
            light?.close()
            listing?.close()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Départ et arrêt ne se croisent jamais. */
    private val lane = Mutex()
    private val recorder = Recorder(context, diagnostics, this)
    private val cameras = Cameras(context)
    private val flow = MutableStateFlow<TakeState>(TakeState.Ready)
    val state: StateFlow<TakeState> = flow.asStateFlow()
    @Volatile private var current: Current? = null

    /** Dernière prise gardée en morceaux. */
    @Volatile private var unmade: String? = null
    private var watch: Job? = null
    private val later = Later(context, library, sending, diagnostics, { flow.value.busy }) { current?.name }

    init {
        later.watch(scope) { flow.first { !it.busy } }
        scope.launch { later.repair() }
        scope.launch { // « libérez de la place, puis rouvrez Témoin » : c'est fait, ne plus le dire
            later.repaired.collect {
                val s = flow.value as? TakeState.Failed ?: return@collect
                if (s.why.kept && unmade?.let(library::pending) == false) seen()
            }
        }
    }

    /** Augmente quand des prises coupées viennent d'être reprises. */
    val repaired get() = later.repaired

    fun camera(facing: Facing): CameraInfo? = try {
        cameras.find(facing)
    } catch (e: Exception) { // service caméra d'Android absent ou occupé
        diagnostics.note("caméra", "$facing introuvable", e)
        null
    }

    fun show(camera: CameraInfo, surface: Surface) = recorder.show(camera, surface)
    fun hide(surface: Surface) = recorder.hide(surface)

    /** « Rouvrez Témoin, puis recommencez » a été lu : rouvert, il n'a plus à le demander. */
    private var refusalRead = false
    fun visible(on: Boolean) {
        recorder.visible(on)
        val refused = (flow.value as? TakeState.Failed)?.why == Failure.ANDROID_REFUSED
        if (on && refused && refusalRead) seen()
        refusalRead = !on && refused
        if (on) repairAgain() // « Rouvrez Témoin : il essaiera encore », même si Android l'avait gardé en mémoire
    }
    private fun repairAgain() { if (!flow.value.busy) scope.launch { later.repairAgain() } }

    fun videos() = library.videos(current?.name)

    /** Le côté filmé par la prise en cours. */
    val filmed get() = current?.camera?.facing

    /** La dernière prise a été lancée en un geste : elle se montre aussi téléphone verrouillé. */
    @Volatile var quick = false
        private set

    /**
     * Demande une prise. [device] : façon dont le téléphone est tenu, en degrés. [asked] : heure de l'appui, pour le
     * diagnostic. À appeler application visible.
     */
    fun ask(
        camera: CameraInfo, device: Int, asked: Long = SystemClock.elapsedRealtime(), quick: Boolean = false,
    ) {
        if (flow.value.busy) return
        this.quick = quick
        val c = Current(Names.take(LocalDateTime.now()), camera, device, asked)
        current = c
        diagnostics.begin(c.name, facts.header())
        sending.expect(c.name)
        change(TakeEvent.Asked)
        try {
            TakeService.start(context)
        } catch (e: IllegalStateException) { // Android refuse un départ quand l'application n'est plus visible
            refused(e)
        }
    }

    /** Android a refusé le service sans lequel la prise s'arrêterait écran éteint. */
    fun refused(e: Exception) {
        diagnostics.note("prise", "service refusé par Android", e)
        change(TakeEvent.Broken(Failure.ANDROID_REFUSED))
        sending.expect(null)
        current = null
        repairAgain()
    }

    /** Le service est au premier plan : filmer. */
    fun begin() {
        scope.launch {
            lane.withLock {
                val c = current?.takeIf { flow.value is TakeState.Starting && !it.started } ?: return@launch
                c.started = true
                try {
                    val take = library.folder(c.name)
                    // Dès le départ : téléphone éteint d'un coup, Android saura qu'il reste quelque chose à envoyer.
                    if (sending.linked) CatchUpJob.planForTake(context, diagnostics)
                    val choice = sending.choice.value
                    diagnostics.note("prise", "en 4G ou 5G : $choice")
                    val width = choice.lightWidth
                    val (list, lightList) = library.create(c.name, light = width != null)
                    val light = lightList?.let { Listing(scope, it, sending, diagnostics) }
                    val listing = Listing(scope, list, sending, diagnostics) { sending.follow(take, list, lightList) }
                    c.listing = listing
                    c.light = light
                    val small = light?.let { LightOutput(library.light(take), checkNotNull(width), it::add, it::end) }
                    // Reliée, la vidéo part par morceaux : filmer jusqu'au bout, la recoller une fois la place faite.
                    val room = !sending.linked
                    recorder.start(c.camera, c.device, library.pieces(take), context.microphoneAllowed(), small, room) {
                        c.pieces += it
                        listing.add(it)
                    }
                    watch = scope.launch { watch(c) }
                } catch (e: Exception) {
                    diagnostics.note("prise", "départ impossible", e)
                    fail(c, Failure.CAMERA)
                }
            }
        }
    }

    private suspend fun watch(c: Current) {
        delay(FIRST_IMAGE_MS)
        if (flow.value is TakeState.Starting) {
            diagnostics.note("prise", "aucune image en $FIRST_IMAGE_MS ms")
            stop("aucune image")
        }
        while (flow.value is TakeState.Recording) {
            diagnostics.note("relevé", "${recorder.progress()} ; ${c.pieces.size} morceaux ; ${facts.health()}")
            val filmed = (flow.value as? TakeState.Recording)?.let { SystemClock.elapsedRealtime() - it.since }
            diagnostics.note("envoi", "filmé $filmed ms ; ${sending.figures()}")
            delay(10_000)
        }
    }

    override fun onFirstImage() {
        val now = SystemClock.elapsedRealtime()
        current?.let { diagnostics.note("prise", "première image ${now - it.askedAt} ms après l'appui") }
        change(TakeEvent.FirstImage(now))
    }

    override fun onProblem(problem: Problem) {
        diagnostics.note("incident", problem.name)
        change(TakeEvent.Trouble(problem))
        if (problem == Problem.STORAGE_FULL) {
            if (flow.value is TakeState.Recording) buzz.failed() // écran éteint, en poche : cela se sent
            stop("téléphone plein")
        }
        if (problem == Problem.PIECE_LOST) scope.launch { // passé, il ne doit pas cacher le reste
            delay(TOLD_MS)
            onRepaired(problem)
        }
    }

    override fun onRepaired(problem: Problem) {
        diagnostics.note("incident", "${problem.name} réparé")
        change(TakeEvent.Repaired(problem))
    }

    /** Arrête et termine la vidéo. Sans effet si rien n'est en cours. */
    fun stop(why: String) {
        if (flow.value !is TakeState.Recording && flow.value !is TakeState.Starting) return
        diagnostics.note("prise", "arrêt : $why")
        change(TakeEvent.Stopping)
        scope.launch {
            lane.withLock {
                val c = current ?: return@launch
                watch?.cancel()
                diagnostics.note("prise", "terminée : ${recorder.stop()} ; ${facts.health()}")
                finish(c)
            }
        }
    }

    private suspend fun finish(c: Current) {
        c.closeLists()
        if (c.pieces.isEmpty()) return fail(c, Failure.CAMERA)
        try {
            val video = library.finish(c.name, c.pieces.toList())
            diagnostics.note("prise", VideoFacts.describe(video))
            library.tidy(c.name)
            current = null
            change(TakeEvent.Saved(c.name))
        } catch (e: Exception) { // les morceaux restent : nouvel essai à la prochaine ouverture
            diagnostics.note("prise", "vidéo non terminée", e)
            unmade = c.name
            // Reliée, elle part par morceaux : ce n'est pas un échec, et l'écran doit dire où en est l'envoi.
            if (!sending.linked) return fail(c, if (e is OneVideo.NoRoom) Failure.ROOM else Failure.FILE)
            current = null
            change(TakeEvent.Saved(c.name))
        }
        repairAgain() // celle qui a été laissée pour cette prise
    }

    private suspend fun fail(c: Current, why: Failure) {
        c.closeLists()
        if (c.pieces.isEmpty()) sending.expect(null)
        val full = context.filesDir.usableSpace < FULL_BYTES
        library.discardEmpty(c.name)
        current = null
        change(TakeEvent.Broken(if (full && why == Failure.CAMERA) Failure.STORAGE_FULL else why))
        repairAgain()
    }

    /** Attend que tout ce qui reste soit parti. Faux si l'ordinateur ne répond pas. */
    suspend fun catchUp(): Boolean {
        flow.first { !it.busy }
        return sending.finishAll { library.waiting(sending.allowed()) }
    }

    fun planCatchUp(soon: Boolean = false) = later.plan(soon)

    /**
     * Supprime ces vidéos du téléphone. À n'appeler qu'après l'empreinte ou le code. Celle que l'ordinateur vient de
     * perdre est gardée : c'est la dernière. Renvoie combien n'y sont plus.
     */
    fun delete(videos: List<Video>): Int {
        val done = videos.filter(library::stillAs).map { it.take }.filter { it != current?.name && library.delete(it) }
        if (sending.linked) sending.removedHere(done)
        if (flow.value.outdated(done, unmade)) seen()
        planCatchUp()
        repairAgain() // de la place vient d'être faite
        return done.size
    }

    /** « Renvoyer » : part maintenant, ou dès que l'ordinateur répondra, Témoin fermé compris. */
    fun sendAgain(take: String): Boolean = sending.again(take, library.app).also { planCatchUp() }

    /** Le message de fin a été vu. */
    fun seen() = change(TakeEvent.Seen)

    private fun change(event: TakeEvent) {
        val before = flow.value
        flow.update { it.after(event) }
        if (flow.value != before) diagnostics.note("état", flow.value.toString())
    }

    private companion object {
        const val FIRST_IMAGE_MS = 10_000L
        const val TOLD_MS = 10_000L
        const val FULL_BYTES = 200L * 1024 * 1024
    }
}
