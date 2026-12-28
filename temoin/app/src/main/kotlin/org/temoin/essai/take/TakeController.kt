package org.temoin.essai.take

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
    private val sending: Sending,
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
    private var watch: Job? = null
    private val later = Later(context, library, sending, diagnostics, { flow.value.busy }) { current?.name }

    init {
        scope.launch { sending.choice.drop(1).collect { planCatchUp() } } // le réveil n'attend plus la même chose
        scope.launch { later.repair() }
        scope.launch {
            sending.state.map { it.arrived }.distinctUntilChanged()
                .collect { takes ->
                    takes.forEach { library.tidy(it) }
                    if (takes.isNotEmpty()) planCatchUp()
                }
        }
        scope.launch { // une vidéo vient de disparaître là-bas : si elle repart toute seule, le réveil doit suivre
            sending.state.map { it.lost }.distinctUntilChanged().collect { if (it > 0) planCatchUp() }
        }
        scope.launch {
            sending.state.map { it.light }.distinctUntilChanged().collect { takes ->
                flow.first { !it.busy } // la fin de la liste arrive avant que la vidéo ne soit assemblée
                // En Wi-Fi la suite arrive déjà : les réveils prévus au départ suffisent.
                if (takes.isNotEmpty() && sending.state.value.waitsWifi) planCatchUp(soon = true)
            }
        }
    }

    fun camera(facing: Facing): CameraInfo? = try {
        cameras.find(facing)
    } catch (e: Exception) { // service caméra d'Android absent ou occupé
        diagnostics.note("caméra", "$facing introuvable", e)
        null
    }

    fun show(camera: CameraInfo, surface: Surface) = recorder.show(camera, surface)
    fun hide(surface: Surface) = recorder.hide(surface)
    fun visible(on: Boolean) {
        recorder.visible(on)
        // « Rouvrez Témoin : il essaiera encore », même si Android l'avait gardé en mémoire.
        if (on && !flow.value.busy) scope.launch { later.repairAgain() }
    }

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
                    recorder.start(c.camera, c.device, library.pieces(take), microphoneAllowed(), small, room) {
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

    private fun microphoneAllowed() =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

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
        if (problem == Problem.STORAGE_FULL) stop("téléphone plein")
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
            library.tidy(c.name, justMade = true)
            current = null
            change(TakeEvent.Saved(c.name))
        } catch (e: Exception) { // les morceaux restent : nouvel essai à la prochaine ouverture
            diagnostics.note("prise", "vidéo non terminée", e)
            fail(c, Failure.FILE)
        }
    }

    private suspend fun fail(c: Current, why: Failure) {
        c.closeLists()
        if (c.pieces.isEmpty()) sending.expect(null)
        val full = context.filesDir.usableSpace < maxOf(FULL_BYTES, c.pieces.sumOf { it.file.length() })
        library.discardEmpty(c.name)
        current = null
        val said = when {
            full && why == Failure.CAMERA -> Failure.STORAGE_FULL
            full && why == Failure.FILE -> Failure.ROOM
            else -> why
        }
        change(TakeEvent.Broken(said))
    }

    /** Attend que tout ce qui reste soit parti. Faux si l'ordinateur ne répond pas. */
    suspend fun catchUp(): Boolean {
        flow.first { !it.busy }
        return sending.finishAll { library.waiting(sending.allowed()) }
    }

    fun planCatchUp(soon: Boolean = false) = later.plan(soon)

    /**
     * Supprime ces vidéos du téléphone. À n'appeler qu'après l'empreinte ou le code. Montrée « à l'abri », une vidéo
     * que l'ordinateur vient de perdre est gardée : c'est la dernière. Renvoie combien n'y sont plus.
     */
    fun delete(videos: List<Video>): Int {
        val sure = videos.filter { it.where != Whereabouts.SAFE || library.where(it.take) == Whereabouts.SAFE }
        val done = sure.map { it.take }.filter { it != current?.name && library.delete(it) }
        if (sending.linked) sending.removedHere(done)
        planCatchUp()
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
