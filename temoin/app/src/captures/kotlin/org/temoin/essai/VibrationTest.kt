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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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
import org.temoin.envoi.Link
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
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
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
        app.ended()
    }

    @Test fun neverMeansNever() {
        app.buzz.choose(Vibration.NEVER)
        touchTheQuickButton()
        later(6_000) // la caméra ne répond pas
        assertEquals(0, felt)
        app.impose(TakeState.Recording(0))
        app.takes.onProblem(Problem.STORAGE_FULL)
        assertEquals(0, felt)
        app.ended()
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
     * Les vibrations de la prise, d'après le diagnostic. Les deux premières suffisent quand une vraie prise finit : la
     * caméra imitée ne donne aucun morceau, la vidéo arrêtée est vide, et une longue de plus le dit à raison.
     */
    private fun vibrations(): List<String> {
        app.diagnostics.flush()
        return checkNotNull(app.filesDir.resolve("diagnostics").listFiles()).flatMap { it.readLines() }
            .filter { "| vibration |" in it && "choisi" !in it }.map { it.substringAfter("| vibration | ") }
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
        assertEquals("rien n'est encore filmé", emptyList<String>(), vibrations().take(2))
        app.impose(TakeState.Recording(0))
        later(500)
        assertEquals(listOf("courte"), vibrations().take(2))
        assertEquals(150, felt)
        window.stopping.held()
        later(500)
        assertEquals("l'arrêt se sent", listOf("courte", "courte, arrêt"), vibrations().take(2))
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
        assertEquals(listOf("courte"), vibrations().take(2))
    }

    /** Une vibration courte veut dire « ça filme » ou « c'est arrêté », jamais « le code est demandé ». */
    @Test fun askingForTheCodeIsNotStopping() {
        app.stopCode.create("4826")
        filmInTemoin()
        app.impose(TakeState.Recording(0))
        window.stopping.prove = { Proof.REFUSED }
        window.stopping.held()
        later(500)
        assertEquals("la vidéo continue", listOf("courte"), vibrations().take(2))
        window.stopping.prove = { Proof.GIVEN }
        window.stopping.held()
        later(500)
        assertEquals(listOf("courte", "courte, arrêt"), vibrations().take(2))
    }

    /** Une prise finie et l'envoi, imposés : combien de fois le téléphone a-t-il vibré pour dire « pas envoyée » ? */
    private fun twice(choice: Vibration = Vibration.FAILURE, then: (MutableStateFlow<Shelter>) -> Unit): Int {
        val buzz = Buzz(app, app.diagnostics).also { it.choose(choice) }
        takes = MutableStateFlow(TakeState.Finishing())
        val shelter = MutableStateFlow(Shelter(Link.GOOD, take = "a"))
        val follow = GlobalScope.launch(Dispatchers.Main) { buzz.follow(takes, shelter) }
        later(100)
        takes.value = TakeState.Done("a")
        then(shelter)
        later(120_000)
        follow.cancel()
        return vibrations().count { it == "deux fois, gardée mais pas envoyée" }
    }

    private lateinit var takes: MutableStateFlow<TakeState>

    /** « Ne vibre pas une fois la vidéo enregistrée mais pas envoyée » (essai de la personne, 01/01/2027). */
    @Test fun aVideoThatDoesNotLeaveIsFelt() {
        for (link in listOf(Link.SILENT, Link.FULL, Link.PASSWORD, Link.STRANGER)) {
            app.filesDir.resolve("diagnostics").listFiles()?.forEach { it.writeText("") }
            assertEquals("$link", 1, twice { it.value = Shelter(link, take = "a") })
        }
        assertEquals("deux fois, et pas une longue", listOf(0L, 400L, 250L, 400L),
            shadowOf(app.getSystemService(Vibrator::class.java)).pattern?.toList())
    }

    @Test fun alwaysSaysItToo() = assertEquals(1, twice(Vibration.ALWAYS) { it.value = Shelter(Link.SILENT) })
    @Test fun neverDoesNotSayIt() = assertEquals(0, twice(Vibration.NEVER) {
        it.value = Shelter(Link.SILENT)
        later(10_000)
        assertEquals(0, felt)
        app.diagnostics.flush()
        app.filesDir.resolve("diagnostics").listFiles()?.forEach { f -> f.writeText("") }
    })

    /** L'ordinateur s'éteint pendant la fin de l'envoi : Témoin ne le remarque qu'après 45 s. */
    @Test fun aComputerThatDiesMeanwhileIsFelt() = assertEquals(1, twice {
        later(45_000)
        it.value = Shelter(Link.SILENT, take = "a")
    })

    @Test fun anEndStillLeavingIsSilent() = assertEquals(0, twice { later(20_000) })
    @Test fun aShortHiccupIsSilent() = assertEquals(0, twice {
        it.value = Shelter(Link.SILENT, take = "a")
        later(8_000) // le Wi-Fi quitté en arrêtant : l'envoi reprend en 4G quelques secondes après
        it.value = Shelter(Link.GOOD, take = "a")
    })

    /** Après 6 s, l'écran oublie la dernière vidéo : ce n'est pas une raison de se taire. */
    @Test fun theScreenForgettingIsNotAnAnswer() = assertEquals(1, twice {
        it.value = Shelter(Link.SILENT, take = "a")
        later(6_000)
        takes.value = TakeState.Ready
    })

    @Test fun aNewTakeEndsTheWait() = assertEquals(0, twice {
        it.value = Shelter(Link.SILENT, take = "a")
        later(6_000)
        takes.value = TakeState.Recording(0)
    })

    /** Muet depuis le début de la prise : rien à attendre, le téléphone est peut-être encore en main. */
    @Test fun aComputerOffAllAlongIsFeltAtOnce() {
        twice {
            it.value = Shelter(Link.SILENT, take = "b")
            takes.value = TakeState.Recording(0)
            later(20_000)
            takes.value = TakeState.Done("b")
            later(2_500)
            assertEquals(1, vibrations().count { v -> v == "deux fois, gardée mais pas envoyée" })
        }
    }

    /** À l'abri, même en copie légère ; ou sans ordinateur relié, où rien ne devait partir. */
    @Test fun whatIsSafeOrAloneIsSilent() {
        assertEquals(0, twice { it.value = Shelter(Link.SILENT, take = "a", light = setOf("a")) })
        assertEquals(0, twice { it.value = Shelter(Link.SILENT, take = "a", arrived = setOf("a")) })
        assertEquals(0, twice { it.value = Shelter(null) })
    }

    /** Arrêtée faute de place : la longue, et pas la courte par-dessus. */
    @Test fun aFullPhoneIsNotAStopOfThePerson() {
        filmInTemoin()
        app.impose(TakeState.Recording(0))
        later(500)
        app.takes.onProblem(Problem.STORAGE_FULL)
        later(500)
        assertEquals(listOf("courte", "longue"), vibrations().take(2))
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
                SettingsScreen("1", Shelter(null), false, null, MobileChoice(), Vibration.ALWAYS, false, null,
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
