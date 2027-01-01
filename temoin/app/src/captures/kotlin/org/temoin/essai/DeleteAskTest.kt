package org.temoin.essai

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.os.Looper
import android.view.WindowManager
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.temoin.contrat.Names
import org.temoin.essai.take.TakeState
import java.io.File
import java.time.Duration
import java.time.LocalDateTime

/**
 * Supprimer, quand l'empreinte n'est pas lue (essai de la personne, 01/01/2027 ; D25). Un code d'arrêt existe : c'est
 * lui, jamais celui du téléphone. Android imité, mais de vrais fichiers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w411dp-h891dp")
class DeleteAskTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as TemoinApp
    private val old = Names.take(LocalDateTime.of(2026, 12, 24, 14, 32))
    private val new = Names.take(LocalDateTime.of(2026, 12, 25, 9, 0))
    private lateinit var window: ActivityController<MainActivity>

    /** Ce qui a été demandé à Android : le doigt, ou le code du téléphone. */
    private var fingers = 0
    private var phones = 0

    @Before fun phone() {
        System.setProperty("robolectric.createActivityContexts", "true")
        app.known()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.HIDE_OVERLAY_WINDOWS,
        )
        for (take in listOf(old, new)) {
            File(app.filesDir, "prises/$take").apply { mkdirs() }.resolve(Names.video(take)).writeText("vidéo")
        }
    }

    private fun later(ms: Long = 500) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Le disque et le contrôle du code se font à part, en vrai temps. */
    private fun really() = repeat(60) {
        Thread.sleep(20)
        later(20)
    }

    private fun see(text: Int) = screen.onNodeWithText(app.getString(text))
    private fun touch(text: Int) = see(text).performScrollTo().performClick().also { later() }
    private fun there(take: String) = File(app.filesDir, "prises/$take").exists()
    private val keypad get() = see(R.string.delete_code_title)

    /** « Mes vidéos », la plus récente, « Supprimer du téléphone », « Supprimer ». */
    private fun ask(
        code: String? = "4826", byPhone: Proof = Proof.REFUSED, byFinger: suspend () -> Proof = { Proof.REFUSED },
    ) {
        if (code != null) app.stopCode.create(code)
        window = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        later()
        window.get().deleting.prove = { fingers++; byFinger() }
        window.get().deleting.provePhone = { phones++; byPhone }
        see(R.string.videos).performClick()
        later()
        touchDelete()
    }

    private fun touchDelete() {
        val shown = screen.onAllNodesWithText(app.getString(R.string.delete))
        repeat(20) { if (shown.fetchSemanticsNodes().isEmpty()) really() } // la liste se lit sur le disque
        see(R.string.delete).performScrollTo().performClick()
        later()
        screen.onNode(hasText(app.getString(R.string.delete_yes)) and hasClickAction()).performScrollTo().performClick()
        later()
    }

    private fun type(code: String) {
        code.forEach { screen.onNodeWithText("$it").performScrollTo().performClick() }
        touch(R.string.code_ok)
        really()
    }

    @Test fun aRefusedFingerLeavesMyCode() {
        ask()
        assertEquals("le doigt d'abord", 1, fingers)
        keypad.assertExists()
        type("1111")
        assertTrue("un mauvais code ne supprime rien", there(new))
        see(R.string.code_wrong).assertExists()
        type("4826")
        assertFalse(there(new))
        assertTrue("celle-là seulement", there(old))
        keypad.assertDoesNotExist()
        assertEquals("jamais le code du téléphone", 0, phones)
    }

    @Test fun aBlockedReaderLeavesMyCode() {
        ask { Proof.NO_FINGER }
        assertEquals(app.getString(R.string.delete_only_code), window.get().said?.text)
        type("4826")
        assertFalse(there(new))
        assertEquals(0, phones)
    }

    @Test fun myFingerIsEnough() {
        ask { Proof.GIVEN }
        really()
        assertFalse(there(new))
        keypad.assertDoesNotExist()
    }

    @Test fun iCanTryMyFingerAgain() {
        val answers = ArrayDeque(listOf(Proof.REFUSED, Proof.GIVEN))
        ask { answers.removeFirst() }
        assertTrue(there(new))
        touch(R.string.delete_finger)
        really()
        assertFalse(there(new))
    }

    /** Sans code d'arrêt, rien n'est à taper dans Témoin : le code du téléphone reste le seul autre moyen. */
    @Test fun withoutMyCodeThePhoneDecides() {
        ask(code = null, byPhone = Proof.GIVEN)
        really()
        keypad.assertDoesNotExist()
        assertEquals(listOf(0, 1), listOf(fingers, phones))
        assertFalse(there(new))
    }

    @Test fun withoutMyCodeARefusalDeletesNothing() {
        ask(code = null)
        really()
        assertTrue(there(new))
        assertEquals(app.getString(R.string.delete_refused), window.get().said?.text)
    }

    /** « Garder » pendant que le code est regardé, ou question d'Android encore ouverte : rien ne part après coup. */
    @Test fun keepingIsFinal() {
        val answer = CompletableDeferred<Proof>()
        ask { answer.await() }
        window.get().deleting.type("4826")
        touch(R.string.delete_no)
        keypad.assertDoesNotExist()
        answer.complete(Proof.GIVEN)
        really()
        assertTrue(there(new))
    }

    /** Les essais sont comptés avec ceux de l'arrêt : sinon l'un servirait à trouver l'autre. */
    @Test fun wrongCodesAreCountedTogether() {
        ask()
        repeat(5) { app.stopCode.attempt("0000") }
        really()
        screen.onNodeWithText(app.getString(R.string.code_wait, "30 s").substringBefore(" 30"), substring = true)
            .assertExists()
        window.get().deleting.type("4826")
        really()
        assertTrue("même le bon attend", there(new))
    }

    /** Écran éteint, ou prise lancée ailleurs : le clavier ne reste pas. */
    @Test fun theKeypadDoesNotStay() {
        ask()
        keypad.assertExists()
        window.pause().stop().restart().start().resume()
        really()
        keypad.assertDoesNotExist()
        touchDelete()
        keypad.assertExists()
        app.impose(TakeState.Recording(0))
        keypad.assertDoesNotExist()
        assertNull("et il ne revient pas après la prise", window.get().deleting.asked)
        assertTrue(there(new))
    }

    @Test fun theKeypadCannotBeCaptured() {
        ask()
        keypad.assertExists()
        fun secret() = window.get().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        assertTrue(secret())
        touch(R.string.delete_no)
        keypad.assertDoesNotExist()
        assertFalse(secret())
    }

    /** Par la vraie question de Témoin à Android, lecteur absent : le clavier, et rien d'autre. */
    @Test fun withoutAReaderTheRealQuestionLeavesMyCode() {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        Shadow.extract<ShadowBiometricManager>(app.getSystemService(BiometricManager::class.java))
            .setCanAuthenticate(false)
        ask { Owner(window.get()).proveByFinger("Supprimer", R.string.code_type) }
        keypad.assertExists()
        assertTrue(there(new))
    }
}
