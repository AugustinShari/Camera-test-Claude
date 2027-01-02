package org.temoin.essai.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.temoin.capture.Facing
import org.temoin.capture.Problem
import org.temoin.essai.BuildConfig
import org.temoin.essai.CameraWindow
import org.temoin.essai.MainActivity
import org.temoin.essai.first.Page
import org.temoin.essai.first.Trial
import org.temoin.essai.send.MissingNotice
import org.temoin.essai.send.Outside
import org.temoin.essai.stop.Demand
import org.temoin.essai.stop.TypedCode
import org.temoin.essai.take.TakeState
import org.temoin.essai.take.Video

enum class Place { FILM, VIDEOS, SETTINGS, SCAN, MOBILE, QUICK, DIAGNOSTIC, HELP, WELCOME }

/** Quel écran montrer. */
@Composable
fun TemoinScreens(window: MainActivity) {
    val first = window.app.first
    var place by rememberSaveable { mutableStateOf(if (first.needed) Place.WELCOME else Place.FILM) }
    val page by first.page.collectAsStateWithLifecycle()
    LaunchedEffect(page) { if (page == null && place == Place.WELCOME) place = Place.FILM }
    var playing by remember { mutableStateOf<Video?>(null) }
    fun back() {
        if (playing != null) playing = null
        else place = when (place) {
            Place.VIDEOS, Place.SETTINGS -> Place.FILM
            Place.SCAN -> if (page != null) Place.WELCOME else Place.SETTINGS
            else -> Place.SETTINGS
        }
    }
    BackHandler(place != Place.FILM && place != Place.WELCOME, ::back) // le premier lancement a le sien
    LaunchedEffect(window.wanted) {
        window.wanted?.let {
            place = it
            first.show(null)
        }
        window.wanted = null
    }
    // Une prise peut commencer ailleurs, par la tuile : ici aussi, c'est elle que l'on voit, avec de quoi l'arrêter. Le
    // lecteur de carré, lui, prendrait la caméra à la prise.
    val state by window.app.takes.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.filming) {
        if (!state.filming) return@LaunchedEffect
        // La vidéo d'essai se montre pareil, puis rend sa page. Une vraie prise l'emporte : Témoin sert déjà.
        if (first.trial.value != Trial.Running) place = Place.FILM
        playing = null
        window.newCode(null)
        window.proving.close()
    }
    // Laissée sans réponse, la question sur l'autre ordinateur ne revient pas plus tard, à la place d'un autre écran.
    LaunchedEffect(place) { if (place != Place.SCAN) window.replace(false) }
    val video = playing.takeIf { !state.filming }
    val here = if (state.filming || place == Place.WELCOME && page == null) Place.FILM else place
    val welcome = page.takeIf { here == Place.WELCOME }
    val demand = window.proving.asked.takeIf { !state.filming }
    when {
        demand != null -> ProveByCode(window, demand) // même devant les quatre pages, qui relient aussi
        welcome != null && (window.cameraAllowed || welcome == Page.PERMISSIONS) ->
            Welcome(window, welcome, { next ->
                if (next == null) {
                    if (first.tells(state)) window.app.takes.seen() // la page 3 l'a déjà dit
                    first.finish()
                    place = Place.FILM
                } else first.show(next)
            }, { place = Place.SCAN }, if (first.needed) null else ({
                first.show(null)
                place = Place.HELP
            }))
        !window.cameraAllowed -> PermissionScreen(window.cameraRefused, window::askPermissions, window::openSettings)
        video != null -> PlayerScreen(video, ::back) { why ->
            window.playFailed(video, why)
            back()
        }
        window.choosingCode && !state.filming -> {
            BackHandler { window.newCode(null) }
            NewCodeScreen(window::newCode) { window.newCode(null) }
        }
        here == Place.FILM -> Film(window, { place = Place.VIDEOS }, { place = Place.SETTINGS }, window::openSettings)
        place == Place.VIDEOS -> Videos(window, ::back) { playing = it }
        place == Place.SETTINGS -> Settings(window, ::back) { place = it }
        place == Place.HELP -> HelpScreen(::back, {
            first.again()
            place = Place.WELCOME
        }, window::shareInstaller)
        place == Place.MOBILE -> {
            val choice by window.app.sending.choice.collectAsStateWithLifecycle()
            MobileScreen(choice, {
                window.app.sending.choose(it)
                window.app.takes.seen() // ce qui était dit de la dernière vidéo ne vaut peut-être plus
            }, ::back)
        }
        place == Place.QUICK -> {
            val quick by window.app.quick.state.collectAsStateWithLifecycle()
            // Relu au retour des réglages d'Android.
            val forgettable by produceState(false) {
                window.repeatOnLifecycle(Lifecycle.State.RESUMED) { value = window.forgettable }
            }
            QuickScreen(quick, window.quickActions(window::stayAwake.takeIf { forgettable }), ::back)
        }
        place == Place.SCAN && window.stranger != null -> {
            BackHandler { window.replace(false) }
            StrangerScreen { yes ->
                window.replace(yes)
                back()
            }
        }
        place == Place.SCAN -> ScanScreen(::back, { code ->
            window.link(code)
            if (window.stranger == null) back()
        }) { seen -> ScanCamera(window.app.diagnostics, { !window.app.takes.state.value.filming }, seen) }
        else -> {
            val lines by produceState(emptyList<String>()) { value = window.readDiagnostic() }
            DiagnosticScreen(lines, ::back)
        }
    }
}

/** Filmer, dans l'une ou l'autre fenêtre. */
@Composable
fun Film(window: CameraWindow, onVideos: () -> Unit, onSettings: () -> Unit, onMicrophone: () -> Unit) {
    val takes = window.app.takes
    val state by takes.state.collectAsStateWithLifecycle()
    val shelter by window.app.sending.state.collectAsStateWithLifecycle()
    var facing by rememberSaveable { mutableStateOf(Facing.BACK) }
    val cameras = remember { Facing.entries.mapNotNull(takes::camera) }
    // Lancée ailleurs, une prise peut filmer de l'autre côté : c'est elle que l'on montre, puis on reste sur elle.
    val filmed = if (state.filming) takes.filmed else null
    val trial by window.app.first.trial.collectAsStateWithLifecycle()
    LaunchedEffect(filmed) { if (filmed != null) facing = filmed }
    val camera = cameras.find { it.facing == (filmed ?: facing) } ?: cameras.firstOrNull()
    val actions = FilmActions(
        choose = { facing = it },
        start = { camera?.let(window::film) },
        stop = window.stopping::held,
        seen = takes::seen,
        videos = onVideos,
        settings = onSettings,
        microphone = onMicrophone,
    )
    // Par-dessus l'image, qui reste en place : l'ôter la couperait un instant dans la vidéo.
    FilmScreen(state, shelter.copy(mute = window.mute), camera?.facing ?: facing, cameras.map { it.facing }, actions,
        trial == Trial.Running) {
        if (camera != null) CameraImage(camera, takes::show, takes::hide)
    }
    // Son alerte passe devant : le clavier cache la phrase d'état.
    val problem = (state as? TakeState.Recording)?.problem
    val alert = phrase(state, shelter).takeIf { problem != null && problem != Problem.NO_SOUND }
    if (window.stopping.open(state)) StopCode(window, alert?.let { stringResource(it.text) })
}

@Composable
private fun StopCode(window: CameraWindow, alert: String?) {
    val stopping = window.stopping
    val typed = stopping.typed
    BackHandler(onBack = stopping::close)
    StopCodeScreen(
        alert, typed.wrong, codeWait(window, typed), typed.busy, stopping::type, stopping::finger, stopping::close,
    )
}

@Composable
private fun ProveByCode(window: MainActivity, demand: Demand) {
    val proving = window.proving
    val typed = proving.typed
    BackHandler(onBack = proving::close)
    OwnerCodeScreen(
        demand.why, demand.count, typed.wrong, codeWait(window, typed), typed.busy, proving::type, proving::finger,
        proving::close,
    )
}

/** Secondes à attendre avant le prochain code. */
@Composable
private fun codeWait(window: CameraWindow, typed: TypedCode): Int {
    val wait by produceState(window.app.stopCode.waitSeconds()) {
        while (true) {
            if (!typed.busy) value = window.app.stopCode.waitSeconds()
            delay(200)
        }
    }
    return wait
}

@Composable
private fun Settings(window: MainActivity, onBack: () -> Unit, onPlace: (Place) -> Unit) {
    val shelter by window.app.sending.state.collectAsStateWithLifecycle()
    val choice by window.app.sending.choice.collectAsStateWithLifecycle()
    val vibration by window.app.buzz.state.collectAsStateWithLifecycle()
    val code by window.app.stopCode.exists.collectAsStateWithLifecycle()
    val written by window.app.diagnostics.on.collectAsStateWithLifecycle()
    val diagnostic = written.takeIf { BuildConfig.DEFINITIF || !written } // toujours écrit dans une version d'essai
    val actions = SettingsActions(
        back = onBack,
        link = { onPlace(Place.SCAN) },
        check = window::checkComputer,
        unlink = window::unlink,
        tailscale = window::openTailscale,
        mobile = { onPlace(Place.MOBILE) },
        quick = { onPlace(Place.QUICK) },
        vibrate = window.app.buzz::choose,
        code = window::chooseCode,
        noCode = window::removeCode,
        share = { window.shareDiagnostic(null) },
        read = { onPlace(Place.DIAGNOSTIC) },
        record = window::keepDiagnostic,
        help = { onPlace(Place.HELP) },
    )
    val outside by produceState<Outside?>(null, shelter.link == null, window.checking) {
        // Relu tant que l'écran est regardé : la personne revient de Tailscale et voit l'étape suivante.
        window.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = withContext(Dispatchers.IO) { window.app.sending.outside() }
                delay(2_000)
            }
        }
    }
    SettingsScreen(
        BuildConfig.VERSION_NAME, shelter, window.checking, outside, choice, vibration, code, diagnostic, actions,
    )
}

@Composable
private fun Videos(window: MainActivity, onBack: () -> Unit, onPlay: (Video) -> Unit) {
    val library = window.app.takes.library
    val shelter by window.app.sending.state.collectAsStateWithLifecycle()
    val choice by window.app.sending.choice.collectAsStateWithLifecycle()
    val written by window.app.diagnostics.on.collectAsStateWithLifecycle()
    val repaired by window.app.takes.repaired.collectAsStateWithLifecycle()
    val videos by produceState<List<Video>?>(
        null, shelter.arrived, shelter.light, shelter.lost, shelter.link == null, window.changes, repaired,
    ) {
        value = withContext(Dispatchers.IO) { window.app.takes.videos() }
    }
    DisposableEffect(Unit) {
        MissingNotice.clear(window)
        onDispose { MissingNotice.clear(window) }
    }
    val actions = VideoActions(
        back = onBack,
        play = onPlay,
        share = window::shareVideo,
        delete = window::delete,
        sendAgain = window::sendAgain.takeIf { shelter.link != null },
        shareDiagnostic = { video: Video -> window.shareDiagnostic(video.take) }.takeIf { written },
        picture = { withContext(Dispatchers.IO) { library.picture(it) } },
    )
    VideosScreen(videos, choice.waitsWifi, actions, refused = shelter.refused)
}
