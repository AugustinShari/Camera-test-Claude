package org.temoin

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Affiche chaque écran hors appareil et en garde une image dans app/build/outputs/roborazzi/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xhdpi", application = android.app.Application::class)
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun show(name: String, content: @Composable () -> Unit) {
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Rec, onPrimary = androidx.compose.ui.graphics.Color.White, background = Bg, surface = Panel)) { Surface(Modifier.fillMaxSize(), color = Bg) { content() } } }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun assistantMenu() = show("1-assistant") { SetupScreen({}, {}) }
    @Test fun assistantComputer() { show("2-ordinateur") { SetupScreen({}, {}) }; rule.onNodeWithText("Mon ordinateur").performClick(); rule.waitForIdle(); rule.onRoot().captureRoboImage("build/outputs/roborazzi/2-ordinateur.png") }
    @Test fun assistantStop() { show("3-arret") { SetupScreen({}, {}) }; rule.onNodeWithText("Arrêter en sécurité").performClick(); rule.waitForIdle(); rule.onRoot().captureRoboImage("build/outputs/roborazzi/3-arret.png") }
    @Test fun assistantTriggers() { show("4-declencheurs") { SetupScreen({}, {}) }; rule.onNodeWithText("Lancer l'enregistrement en un geste").performClick(); rule.waitForIdle(); rule.onRoot().captureRoboImage("build/outputs/roborazzi/4-declencheurs.png") }
    @Test fun settings() = show("5-reglages") { SettingsScreen({}, {}, {}) }
    /** Code collé : numéro à comparer avec celui de l'ordinateur, avant de relier quoi que ce soit. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test fun pastedCodeAsksForTheControlNumber() {
        val code = PairingCode("temoin", "secret", List(32) { "AB" }.joinToString(":"), listOf("https://192.168.1.20:8443")); val s = Settings(rule.activity); val before = s.pcUrl
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme(primary = Rec, background = Bg, surface = Panel)) { Surface(Modifier.fillMaxSize()) { SetupScreen({}, {}) } } }
        rule.onNodeWithText("Mon ordinateur").performClick(); rule.onNodeWithText("Pas de caméra ? Coller le code").performScrollTo().performClick()
        rule.onNodeWithText("Code temoin://…").performScrollTo().performTextInput(code.encode()); rule.onNodeWithText("Relier").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText(code.control).assertExists(); com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/8-numero-de-controle.png")
        rule.onNodeWithText("Non").performClick(); rule.waitForIdle(); org.junit.Assert.assertEquals(before, s.pcUrl)
    }
    @Test fun outsideCard() {
        val s = Settings(rule.activity).apply { pcUrl = "https://192.168.1.20:8443" }
        show("6-dehors-a-faire") { OutsideCard(s) {} }
    }
    @Test fun outsideCardReady() {
        val s = Settings(rule.activity).apply { pcUrl = "https://mon-pc.tail1.ts.net:8443" }
        show("7-dehors-etapes") { OutsideCard(s) {} }
    }
}
