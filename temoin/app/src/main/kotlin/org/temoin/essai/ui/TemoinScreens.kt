package org.temoin.essai.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.temoin.capture.Facing
import org.temoin.essai.BuildConfig
import org.temoin.essai.MainActivity
import org.temoin.essai.take.Video

private enum class Place { FILM, VIDEOS, SETTINGS, DIAGNOSTIC }

/** Quel écran montrer. */
@Composable
fun TemoinScreens(window: MainActivity) {
    var place by rememberSaveable { mutableStateOf(Place.FILM) }
    var playing by remember { mutableStateOf<Video?>(null) }
    fun back() {
        if (playing != null) playing = null
        else place = if (place == Place.DIAGNOSTIC) Place.SETTINGS else Place.FILM
    }
    BackHandler(place != Place.FILM, ::back)
    val video = playing
    when {
        !window.cameraAllowed -> PermissionScreen(window.cameraRefused, window::askPermissions, window::openSettings)
        video != null -> PlayerScreen(video, ::back) { why ->
            window.playFailed(video, why)
            back()
        }
        place == Place.FILM -> Film(window, { place = Place.VIDEOS }, { place = Place.SETTINGS })
        place == Place.VIDEOS -> Videos(window, ::back) { playing = it }
        place == Place.SETTINGS ->
            SettingsScreen(BuildConfig.VERSION_NAME, ::back, { window.shareDiagnostic(null) }) {
                place = Place.DIAGNOSTIC
            }
        else -> {
            val lines by produceState(emptyList<String>()) { value = window.readDiagnostic() }
            DiagnosticScreen(lines, ::back)
        }
    }
}

@Composable
private fun Film(window: MainActivity, onVideos: () -> Unit, onSettings: () -> Unit) {
    val takes = window.app.takes
    val state by takes.state.collectAsStateWithLifecycle()
    var facing by rememberSaveable { mutableStateOf(Facing.BACK) }
    val cameras = remember { Facing.entries.mapNotNull(takes::camera) }
    val camera = cameras.find { it.facing == facing } ?: cameras.firstOrNull()
    val actions = FilmActions(
        choose = { facing = it },
        start = { camera?.let(window::film) },
        stop = { takes.stop("appui long") },
        seen = takes::seen,
        videos = onVideos,
        settings = onSettings,
    )
    FilmScreen(state, camera?.facing ?: facing, cameras.map { it.facing }, actions) {
        if (camera != null) CameraImage(camera, takes::show, takes::hide)
    }
}

@Composable
private fun Videos(window: MainActivity, onBack: () -> Unit, onPlay: (Video) -> Unit) {
    val library = window.app.takes.library
    val videos by produceState<List<Video>?>(null) { value = withContext(Dispatchers.IO) { library.videos() } }
    val actions = VideoActions(
        back = onBack,
        play = onPlay,
        share = window::shareVideo,
        shareDiagnostic = { window.shareDiagnostic(it.take) },
        picture = { withContext(Dispatchers.IO) { library.picture(it) } },
    )
    VideosScreen(videos, actions)
}
