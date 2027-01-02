package org.temoin.essai

import android.Manifest
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.temoin.PairingCode
import org.temoin.essai.first.FirstRun
import org.temoin.essai.first.Page
import org.temoin.essai.first.Trial
import org.temoin.essai.quick.QuickActivity
import org.temoin.essai.take.Failure
import org.temoin.essai.take.TakeState
import java.time.Duration

/** Le premier lancement en quatre pages, dans un Android imité : ni vraie caméra, ni ordinateur. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class FirstRunTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as TemoinApp
    private val computer =
        PairingCode("temoin", "secret", List(32) { "AA" }.joinToString(":"), listOf("https://192.168.1.2:8443"))

    @Before fun phone() {
        System.setProperty("robolectric.createActivityContexts", "true")
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    private fun allow() =
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    private fun later(ms: Long = 500) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun open(action: String = Intent.ACTION_MAIN) =
        Robolectric.buildActivity(MainActivity::class.java, Intent(action)).setup().also { later() }
    private fun see(text: Int) = screen.onNodeWithText(app.getString(text))
    private fun touch(text: Int) = see(text).performClick().also { later() }
    private fun atFilm() = screen.onNodeWithContentDescription(app.getString(R.string.film)).assertExists()

    @Test fun fromTheFirstOpeningToFilming() {
        val window = open()
        see(R.string.permission_title).assertExists()
        touch(R.string.permission_go)
        val asked = shadowOf(window.get()).lastRequestedPermission
        assertTrue("la caméra et le micro", asked.requestedPermissions.toList()
            .containsAll(listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)))
        see(R.string.permission_title).assertExists()
        allow()
        window.get().onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions,
            IntArray(asked.requestedPermissions.size))
        later()
        see(R.string.welcome_computer).assertExists()
        touch(R.string.welcome_later)
        see(R.string.welcome_quick).assertExists() // sans ordinateur, la vidéo d'essai n'aurait nulle part où aller
        touch(R.string.welcome_later)
        atFilm()
        window.pause().stop().destroy()
        open()
        atFilm()
    }

    /** Le jour venu, une mise à jour ne doit pas mettre quatre pages entre la personne et le bouton rouge. */
    @Test fun whoAlreadyUsesTemoinNeverSeesIt() {
        val prefs = app.getSharedPreferences("premier-lancement", 0)
        fun started(used: Boolean) = FirstRun(app, app.takes, app.diagnostics, MainScope(), used)
        prefs.edit().clear().commit()
        assertFalse(started(used = true).needed)
        assertFalse("et jamais plus tard, vidéos supprimées", started(used = false).needed)
        prefs.edit().clear().commit()
        assertTrue(started(used = false).needed)
        assertTrue("relié, puis fermé par Android : on reprend", started(used = true).needed)
    }

    @Test fun closedInTheMiddleItGoesOnWhereItWas() {
        assertEquals(Page.PERMISSIONS, Page.first(allowed = false, linked = false))
        allow()
        val window = open()
        see(R.string.welcome_computer).assertExists()
        app.sending.link(computer)
        window.pause().stop().destroy()
        app.first.show(null) // Android a fermé Témoin : la page n'est gardée qu'en mémoire
        open()
        see(R.string.trial_title).assertExists()
        app.sending.unlink()
    }

    @Test fun readingTheSquareComesBackToThePage() {
        allow()
        val window = open()
        touch(R.string.welcome_scan)
        see(R.string.scan_text).assertExists()
        window.get().onBackPressedDispatcher.onBackPressed()
        later()
        see(R.string.welcome_computer).assertExists()
        app.sending.link(computer)
        val limit = System.currentTimeMillis() + 5_000 // l'envoi le dit depuis un autre fil
        while (app.sending.state.value.link == null && System.currentTimeMillis() < limit) Thread.sleep(20)
        later()
        see(R.string.welcome_computer).assertDoesNotExist()
        app.sending.unlink()
    }

    @Test fun theTrialStopsByItselfAndGivesItsPageBack() {
        allow()
        app.sending.link(computer)
        open()
        app.first.film { app.impose(TakeState.Starting()) }
        app.impose(TakeState.Recording(1))
        screen.onNodeWithContentDescription("Arrêter la vidéo", substring = true).assertExists()
        later(4_000)
        assertTrue("encore", app.takes.state.value is TakeState.Recording)
        later(2_000)
        assertTrue("arrêtée seule", app.takes.state.value is TakeState.Finishing)
        see(R.string.trial_ending).assertExists()
        app.impose(TakeState.Done("a"))
        assertEquals(Trial.Filmed("a"), app.first.trial.value)
        see(R.string.trial_ending).assertDoesNotExist()
        see(R.string.trial_title).assertDoesNotExist()
        assertTrue("les pages ne sont pas finies", app.first.needed)
        app.sending.unlink()
    }

    /** S6 : la vidéo d'essai s'arrête sans code. Elle ne doit jamais arrêter la prise d'une autre. */
    @Test fun theTrialNeverStopsAnotherTake() {
        app.impose(TakeState.Recording(1))
        app.first.film { error("déjà en train de filmer") }
        later(10_000)
        assertEquals(TakeState.Recording(1), app.takes.state.value)
        app.impose(TakeState.Ready)
        app.first.film { app.impose(TakeState.Starting()) }
        app.impose(TakeState.Recording(2))
        later(1_000)
        app.impose(TakeState.Done("a")) // arrêtée à la main, puis une vraie prise commence
        app.impose(TakeState.Recording(3))
        later(10_000)
        assertEquals(TakeState.Recording(3), app.takes.state.value)
    }

    @Test fun aTrialThatFailsSaysSo() {
        app.first.film { app.impose(TakeState.Starting()) }
        app.impose(TakeState.Failed(Failure.CAMERA))
        assertEquals(Trial.Failed(Failure.CAMERA), app.first.trial.value)
    }

    /** Filmé pour de vrai, par la tuile, au milieu des pages : l'état de cette vidéo passe avant elles. */
    @Test fun aRealTakeEndsTheWelcome() {
        allow()
        open()
        app.impose(TakeState.Recording(1))
        screen.onNodeWithContentDescription("Arrêter la vidéo", substring = true).assertExists()
        app.impose(TakeState.Done("a"))
        atFilm()
        see(R.string.done).assertExists()
        assertFalse(app.first.needed)
    }

    @Test fun itIsSeenAgainFromTheHelp() {
        allow()
        app.known()
        val window = open("SETTINGS")
        see(R.string.help_open).performScrollTo()
        touch(R.string.help_open)
        see(R.string.limit_proof).assertExists()
        see(R.string.help_welcome_open).performScrollTo()
        touch(R.string.help_welcome_open)
        see(R.string.welcome_ready).assertExists() // Android n'a plus rien à demander : ne pas l'annoncer
        window.get().onBackPressedDispatcher.onBackPressed()
        later()
        see(R.string.help_welcome_open).assertExists()
        assertFalse("revoir n'oblige pas à recommencer", app.first.needed)
    }

    /** Tuile posée avant la première ouverture : sans autorisation, elle ouvre Témoin sur Filmer, pas sur les pages. */
    @Test fun filmingWithoutThePagesCountsToo() {
        allow()
        open("FILM")
        atFilm()
        app.impose(TakeState.Recording(1))
        app.impose(TakeState.Done("a"))
        later()
        assertFalse(app.first.needed)
    }

    /** Fenêtre laissée sur une page, prise faite par la tuile : au retour, c'est de cette vidéo que l'on parle. */
    @Test fun aRealTakeBehindTheScreenClosesThePages() {
        allow()
        val window = open()
        see(R.string.welcome_computer).assertExists()
        window.pause().stop()
        app.impose(TakeState.Recording(1))
        later()
        app.impose(TakeState.Done("b"))
        later()
        window.restart().start().resume()
        later()
        atFilm()
        see(R.string.done).assertExists()
        assertFalse(app.first.needed)
    }

    /** « Ça filme déjà », a dit la vibration : la vidéo ne doit plus s'arrêter seule. */
    @Test fun theQuickButtonTurnsTheTrialIntoARealTake() {
        allow()
        app.first.film { app.impose(TakeState.Starting()) }
        app.impose(TakeState.Recording(1))
        later(1_000)
        Robolectric.buildActivity(QuickActivity::class.java, QuickActivity.film(app)).setup()
        later(10_000)
        assertEquals(TakeState.Recording(1), app.takes.state.value)
        assertEquals(Trial.None, app.first.trial.value)
    }

    /** Finir les pages n'efface que ce qui est dit de la vidéo d'essai. */
    @Test fun thePagesOnlySpeakOfTheirOwnVideo() {
        app.first.film { app.impose(TakeState.Starting()) }
        app.impose(TakeState.Done("essai"))
        assertTrue(app.first.tells(TakeState.Done("essai")))
        assertFalse(app.first.tells(TakeState.Done("autre", storageFull = true)))
        app.first.finish()
        assertFalse(app.first.tells(TakeState.Done("essai")))
    }

    /** La 1.0 par-dessus la 0.9.1 n'en reprend rien : sans ces pages, pas d'ordinateur relié, et rien ne le disait. */
    @Test fun installedOverTheOldOneItIsShown() {
        val info = shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
        info.firstInstallTime = 5
        info.lastUpdateTime = 6
        app.getSharedPreferences("premier-lancement", 0).edit().clear().commit()
        app.onCreate()
        assertTrue(app.first.needed)
    }

    /** Un code créé dans la 0.9.1 ne vaut plus rien : sans un mot, la personne s'y fierait le jour venu. */
    @Test fun theOldStopCodeIsSaidLost() {
        allow()
        app.getSharedPreferences("settings", 0).edit().putString("stop_pin", "4826").commit()
        app.getSharedPreferences("premier-lancement", 0).edit().clear().commit()
        app.onCreate()
        open()
        touch(R.string.welcome_later)
        see(R.string.welcome_old_code).assertExists()
        app.stopCode.create("4826")
        later()
        see(R.string.welcome_old_code).assertDoesNotExist()
    }

    /** Il part par le partage d'Android : rien d'autre que l'adresse de la page. */
    @Test fun theInstallerIsSentAsALink() {
        allow()
        open()
        touch(R.string.welcome_installer)
        val sent = shadowOf(app).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, sent.action)
        assertTrue(app.getString(R.string.installer_page) in sent.getStringExtra(Intent.EXTRA_TEXT)!!)
    }
}
