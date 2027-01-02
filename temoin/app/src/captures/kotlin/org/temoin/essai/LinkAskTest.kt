package org.temoin.essai

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import org.temoin.essai.first.Page
import org.temoin.essai.take.TakeState
import java.time.Duration

/**
 * Relier un ordinateur, ou retirer le sien, quand un code d'arrêt existe (choix de la personne, 02/01/2027 ; D26) :
 * l'empreinte ou ce code, jamais celui du téléphone. Sans code d'arrêt : SecurityTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w411dp-h891dp")
class LinkAskTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as TemoinApp
    private var phones = 0

    @Before fun phone() {
        System.setProperty("robolectric.createActivityContexts", "true")
        app.known()
        app.stopCode.create("4826")
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.HIDE_OVERLAY_WINDOWS,
        )
    }

    private fun code(seed: Char) = PairingCode("temoin", "secret", List(32) { "$seed$seed" }.joinToString(":"),
        listOf("https://192.168.1.2:8443"))

    private fun later() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))

    /** Le contrôle du code se fait à part, en vrai temps. */
    private fun really() = repeat(60) {
        Thread.sleep(20)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
    }

    private fun open(byFinger: Proof = Proof.REFUSED): MainActivity {
        val window = Robolectric.buildActivity(MainActivity::class.java, Intent("SETTINGS")).setup().get()
        later()
        see(R.string.computer).assertExists() // dessiné : ce qu'il fait en s'ouvrant est fini
        window.proving.prove = { byFinger }
        window.proving.provePhone = { phones++; Proof.GIVEN }
        return window
    }

    private fun see(text: Int) = screen.onNodeWithText(app.getString(text))
    private val keypad get() = see(R.string.ask_title)

    private fun type(code: String) {
        code.forEach { screen.onNodeWithText("$it").performScrollTo().performClick() }
        see(R.string.code_ok).performScrollTo().performClick()
        really()
    }

    @Test fun myCodeRemovesMyComputer() {
        app.sending.link(code('A'))
        open()
        later()
        val remove = screen.onAllNodesWithText(app.getString(R.string.computer_remove))
        remove[0].performScrollTo().performClick() // le second est celui du code d'arrêt
        later()
        see(R.string.computer_remove_yes).performScrollTo().performClick()
        later()
        see(R.string.unlink_finger).assertExists()
        type("1111")
        assertTrue("un mauvais code ne retire rien", app.sending.linked)
        type("4826")
        assertFalse(app.sending.linked)
        keypad.assertDoesNotExist()
        assertEquals("jamais le code du téléphone", 0, phones)
    }

    /** Même sans verrouillage du téléphone : le code d'arrêt, lui, existe toujours. */
    @Test fun myCodeLinksAComputer() {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(false)
        val window = open(Proof.NO_FINGER)
        window.link(code('A'))
        later()
        assertFalse("pas avant la preuve", app.sending.linked)
        see(R.string.link_finger).assertExists()
        type("4826")
        assertTrue(app.sending.linked)
        assertEquals(0, phones)
    }

    @Test fun myFingerIsEnough() {
        val window = open(Proof.GIVEN)
        window.link(code('A'))
        really()
        assertTrue(app.sending.linked)
        keypad.assertDoesNotExist()
    }

    @Test fun cancellingChangesNothing() {
        app.sending.link(code('A'))
        val window = open()
        val mine = app.sending.computer
        window.link(code('B'))
        window.replace(true)
        later()
        keypad.assertExists()
        see(R.string.code_cancel).performScrollTo().performClick()
        really()
        keypad.assertDoesNotExist()
        assertEquals(mine, app.sending.computer)
    }

    /** « Revoir les quatre pages » relie aussi : le clavier passe devant elles, sinon rien ne répondrait. */
    @Test fun theKeypadShowsOverTheFourPages() {
        val window = open()
        see(R.string.help_open).performScrollTo().performClick()
        later()
        see(R.string.help_welcome_open).performScrollTo().performClick()
        later()
        app.first.show(Page.COMPUTER)
        later()
        window.link(code('A'))
        later()
        keypad.assertExists()
        type("4826")
        assertTrue(app.sending.linked)
        assertEquals("la page est restée", Page.COMPUTER, app.first.page.value)
    }

    /** Une prise commence ailleurs : plus de clavier, et le doigt posé après coup ne change pas d'ordinateur. */
    @Test fun aTakeCancelsTheQuestion() {
        val window = open()
        val answer = CompletableDeferred<Proof>()
        window.proving.prove = { answer.await() }
        window.link(code('A'))
        later()
        app.impose(TakeState.Recording(0))
        keypad.assertDoesNotExist()
        assertNull(window.proving.asked)
        answer.complete(Proof.GIVEN)
        really()
        assertFalse(app.sending.linked)
    }

    /** La touche latérale couvre Réglages : son écran ne s'y redessine plus, et la question d'Android reste ouverte. */
    private fun answeredBehindATake() {
        app.sending.link(code('A'))
        val settings = Robolectric.buildActivity(MainActivity::class.java, Intent("SETTINGS")).setup()
        later()
        val answer = CompletableDeferred<Proof>()
        settings.get().proving.prove = { answer.await() }
        settings.get().proving.provePhone = { answer.await() }
        settings.get().unlink()
        later()
        settings.pause().stop()
        app.impose(TakeState.Recording(1))
        answer.complete(Proof.GIVEN)
        really()
        assertTrue("l'envoi de cette vidéo continue", app.sending.linked)
    }

    @Test fun nothingChangesBehindATake() = answeredBehindATake()

    @Test fun norWithoutAStopCode() {
        app.stopCode.remove()
        answeredBehindATake()
    }
}
