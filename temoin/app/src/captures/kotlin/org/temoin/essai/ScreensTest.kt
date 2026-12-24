package org.temoin.essai

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.temoin.capture.Facing
import org.temoin.capture.Problem
import org.temoin.essai.take.Failure
import org.temoin.essai.take.TakeState
import org.temoin.essai.take.Video
import org.temoin.essai.ui.DiagnosticScreen
import org.temoin.essai.ui.FilmActions
import org.temoin.essai.ui.FilmScreen
import org.temoin.essai.ui.PermissionScreen
import org.temoin.essai.ui.SettingsScreen
import org.temoin.essai.ui.TemoinTheme
import org.temoin.essai.ui.VideoActions
import org.temoin.essai.ui.VideosScreen
import java.io.File
import java.time.LocalDateTime

/** Chaque écran en image, à la taille du Galaxy S25 Ultra, téléphone droit puis couché. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class ScreensTest(private val sense: String, private val size: String) {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(name: String, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers("+fr-$size-hdpi")
        rule.activityRule.scenario.recreate()
        rule.mainClock.autoAdvance = false
        rule.setContent { TemoinTheme(content) }
        rule.mainClock.advanceTimeBy(500)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$sense-$name.png")
    }

    private fun film(name: String, state: TakeState) = show(name) {
        FilmScreen(state, Facing.BACK, Facing.entries, FilmActions()) {
            Box(Modifier.fillMaxSize().background(Color(0xFF8FA3B5)))
        }
    }

    @Test fun ready() = film("1-pret", TakeState.Ready)
    @Test fun starting() = film("2-demarrage", TakeState.Starting())
    @Test fun recording() = film("3-en-cours", TakeState.Recording(0))
    @Test fun trouble() = film("4-incident", TakeState.Recording(0, Problem.CAMERA_LOST))
    @Test fun finishing() = film("5-fin", TakeState.Finishing())
    @Test fun done() = film("6-terminee", TakeState.Done("a"))
    @Test fun failed() = film("7-echec", TakeState.Failed(Failure.CAMERA))
    @Test fun videos() = show("8-videos") {
        val at = LocalDateTime.of(2026, 12, 24, 14, 32)
        val videos = listOf(Video("b", at, File("b"), 76_000), Video("a", at.minusHours(3), File("a"), 3_700_000))
        VideosScreen(videos, VideoActions())
    }
    @Test fun settings() = show("9-reglages") { SettingsScreen(BuildConfig.VERSION_NAME, {}, {}, {}) }
    @Test fun diagnostic() = show("10-diagnostic") {
        DiagnosticScreen(List(40) { "15:00:0$it.120 | +$it.120 s | relevé | 300 images, 0 perdues" }) {}
    }
    @Test fun permission() = show("11-autorisation") { PermissionScreen(false, {}, {}) }
    @Test fun permissionRefused() = show("12-autorisation-refusee") { PermissionScreen(true, {}, {}) }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun senses() = listOf(arrayOf("droit", "w412dp-h892dp-port"), arrayOf("couche", "w892dp-h412dp-land"))
    }
}
