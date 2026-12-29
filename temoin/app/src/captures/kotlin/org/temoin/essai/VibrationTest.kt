package org.temoin.essai

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Looper
import android.os.Vibrator
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.temoin.capture.Facing
import org.temoin.capture.Problem
import org.temoin.essai.quick.Buzz
import org.temoin.essai.quick.QuickActivity
import org.temoin.essai.quick.Vibration
import org.temoin.essai.send.MobileChoice
import org.temoin.essai.send.Shelter
import org.temoin.essai.take.TakeState
import org.temoin.essai.ui.SettingsActions
import org.temoin.essai.ui.SettingsScreen
import org.temoin.essai.ui.TemoinTheme
import java.time.Duration

/** Être discret est parfois une nécessité : la personne choisit quand le téléphone vibre (D22). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w411dp-h891dp")
class VibrationTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = RuntimeEnvironment.getApplication() as TemoinApp
    private val felt get() = shadowOf(app.getSystemService(Vibrator::class.java)).milliseconds

    @Before fun phone() {
        System.setProperty("robolectric.createActivityContexts", "true")
        app.known()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.HIDE_OVERLAY_WINDOWS,
        )
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        val back = ShadowCameraCharacteristics.newCameraCharacteristics()
        Shadow.extract<ShadowCameraCharacteristics>(back)
            .set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_BACK)
        shadowOf(app.getSystemService(CameraManager::class.java)).addCamera("0", back)
    }

    private fun later(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun touchTheQuickButton() =
        Robolectric.buildActivity(QuickActivity::class.java, QuickActivity.film(app)).setup().also { later(1_000) }

    @Test fun withoutChoosingItVibratesAsBefore() = assertEquals(Vibration.ALWAYS, app.buzz.state.value)

    @Test fun onlyFailuresAreFelt() {
        app.buzz.choose(Vibration.FAILURE)
        touchTheQuickButton()
        app.impose(TakeState.Recording(0))
        assertEquals("ça filme, sans bruit", 0, felt)
        app.takes.onProblem(Problem.STORAGE_FULL)
        assertEquals("ne filme plus", 900, felt)
    }

    @Test fun neverMeansNever() {
        app.buzz.choose(Vibration.NEVER)
        touchTheQuickButton()
        later(6_000) // la caméra ne répond pas
        assertEquals(0, felt)
        app.impose(TakeState.Recording(0))
        app.takes.onProblem(Problem.STORAGE_FULL)
        assertEquals(0, felt)
    }

    /** Sans vibration, la personne ne peut plus dire ce qu'elle a senti : le diagnostic le dit à sa place. */
    @Test fun aSilencedVibrationIsWrittenDown() {
        app.buzz.choose(Vibration.NEVER)
        app.buzz.failed()
        app.diagnostics.flush()
        val lines = checkNotNull(app.filesDir.resolve("diagnostics").listFiles()).flatMap { it.readLines() }
        assertTrue("$lines", lines.any { "| vibration |" in it && "tue" in it })
    }

    @Test fun theChoiceOutlivesTemoin() {
        app.buzz.choose(Vibration.FAILURE)
        assertEquals(Vibration.FAILURE, Buzz(app, app.diagnostics).state.value)
    }

    /**
     * Les deux premières vibrations de la prise, d'après le diagnostic. La caméra imitée ne donne aucun morceau : une
     * fois arrêtée, la vidéo est vide, et une longue de plus le dit à raison.
     */
    private fun vibrations(): List<String> {
        app.diagnostics.flush()
        return checkNotNull(app.filesDir.resolve("diagnostics").listFiles()).flatMap { it.readLines() }
            .filter { "| vibration |" in it && "choisi" !in it }.map { it.substringAfter("| vibration | ") }.take(2)
    }

    private fun filmInTemoin() {
        Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
            .also { window = it.get(); later(500) }
        app.takes.ask(checkNotNull(app.takes.camera(Facing.BACK)), 0)
        later(500)
    }
    private lateinit var window: MainActivity

    /** « Toujours » ne vibrait que par le bouton rapide (essai de la personne, 29/12/2026). */
    @Test fun filmingFromTemoinIsFeltToo() {
        filmInTemoin()
        assertEquals("rien n'est encore filmé", emptyList<String>(), vibrations())
        app.impose(TakeState.Recording(0))
        later(500)
        assertEquals(listOf("courte"), vibrations())
        assertEquals(150, felt)
        window.stopping.held()
        later(500)
        assertEquals("l'arrêt se sent", listOf("courte", "courte, arrêt"), vibrations())
    }

    @Test fun aSilentCameraIsFeltInTemoinToo() {
        app.buzz.choose(Vibration.FAILURE)
        filmInTemoin()
        later(5_000)
        assertEquals(900, felt)
    }

    @Test fun theQuickButtonIsFeltOnlyOnce() {
        touchTheQuickButton()
        app.impose(TakeState.Recording(0))
        later(500)
        assertEquals(listOf("courte"), vibrations())
    }

    /** Une vibration courte veut dire « ça filme » ou « c'est arrêté », jamais « le code est demandé ». */
    @Test fun askingForTheCodeIsNotStopping() {
        app.stopCode.create("4826")
        filmInTemoin()
        app.impose(TakeState.Recording(0))
        window.stopping.prove = { Proof.REFUSED }
        window.stopping.held()
        later(500)
        assertEquals("la vidéo continue", listOf("courte"), vibrations())
        window.stopping.prove = { Proof.GIVEN }
        window.stopping.held()
        later(500)
        assertEquals(listOf("courte", "courte, arrêt"), vibrations())
    }

    /** Arrêtée faute de place : la longue, et pas la courte par-dessus. */
    @Test fun aFullPhoneIsNotAStopOfThePerson() {
        filmInTemoin()
        app.impose(TakeState.Recording(0))
        later(500)
        app.takes.onProblem(Problem.STORAGE_FULL)
        later(500)
        assertEquals(listOf("courte", "longue"), vibrations())
    }

    @Test fun neverIsSilentInTemoinToo() {
        app.buzz.choose(Vibration.NEVER)
        filmInTemoin()
        app.impose(TakeState.Recording(0))
        window.stopping.held()
        later(500)
        assertEquals(0, felt)
    }

    @Test fun itIsChosenInSettings() {
        var chosen: Vibration? = null
        rule.setContent {
            TemoinTheme {
                SettingsScreen("1", Shelter(null), false, null, MobileChoice(), Vibration.ALWAYS, false,
                    SettingsActions(vibrate = { chosen = it }))
            }
        }
        for ((text, wanted) in listOf(
            R.string.vibration_failure to Vibration.FAILURE, R.string.vibration_never to Vibration.NEVER,
            R.string.vibration_always to Vibration.ALWAYS,
        )) {
            rule.onNodeWithText(app.getString(text)).performScrollTo().performClick()
            assertEquals(wanted, chosen)
        }
    }
}
