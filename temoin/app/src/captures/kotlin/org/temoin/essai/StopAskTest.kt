package org.temoin.essai

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Looper
import android.view.WindowManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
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
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.temoin.capture.Problem
import org.temoin.essai.quick.QuickActivity
import org.temoin.essai.stop.Answer
import org.temoin.essai.take.TakeState
import java.time.Duration

/** S6 : avec un code d'arrêt, l'appui long ne suffit plus, dans l'une et l'autre fenêtre. Android imité. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w411dp-h891dp")
class StopAskTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as TemoinApp
    private val guard get() = shadowOf(app.getSystemService(KeyguardManager::class.java))

    @Before fun phone() {
        System.setProperty("robolectric.createActivityContexts", "true")
        app.known()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.HIDE_OVERLAY_WINDOWS,
        )
        val back = ShadowCameraCharacteristics.newCameraCharacteristics()
        Shadow.extract<ShadowCameraCharacteristics>(back)
            .set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_BACK)
        shadowOf(app.getSystemService(CameraManager::class.java)).addCamera("0", back)
    }

    private fun later(ms: Long = 500) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun open() = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        .also { later() }

    private fun see(text: Int, vararg with: Any) = screen.onNodeWithText(app.getString(text, *with))
    private fun hold() {
        screen.onNodeWithContentDescription(app.getString(R.string.stop))
            .performSemanticsAction(SemanticsActions.OnLongClick)
        later()
    }

    private fun type(code: String) {
        code.forEach { screen.onNodeWithText("$it").performScrollTo().performClick() }
        see(R.string.code_ok).performScrollTo().performClick()
        repeat(100) { // le contrôle se fait à part, en vrai temps
            Thread.sleep(20)
            later(20)
        }
    }

    private val filming get() = app.takes.state.value is TakeState.Recording

    @Test fun withoutACodeTheLongPressStops() {
        open()
        app.impose(TakeState.Recording(0))
        hold()
        assertFalse(filming)
    }

    @Test fun aWrongCodeStopsNothingAndTheRightOneStops() {
        app.stopCode.create("4826")
        open()
        app.impose(TakeState.Recording(0))
        hold()
        assertTrue("le code est demandé", filming)
        type("1111")
        assertTrue("mauvais code", filming)
        see(R.string.code_wrong).assertExists()
        type("4826")
        assertFalse("bon code", filming)
    }

    /** Lancée en un geste, la prise se montre téléphone verrouillé : c'est là qu'un voleur l'arrêterait. */
    @Test fun theQuickWindowAsksToo() {
        guard.setKeyguardLocked(true)
        app.stopCode.create("4826")
        Robolectric.buildActivity(QuickActivity::class.java, QuickActivity.film(app)).setup()
        later(1_000)
        app.impose(TakeState.Recording(0))
        hold()
        assertTrue(filming)
        type("4826")
        assertFalse(filming)
    }

    /** Écran éteint puis rallumé, ou prise finie : l'image et la phrase d'état d'abord, pas un clavier oublié là. */
    @Test fun theKeypadDoesNotStay() {
        app.stopCode.create("4826")
        val window = open()
        app.impose(TakeState.Recording(0))
        hold()
        see(R.string.code_title).assertExists()
        window.pause().stop().restart().start().resume()
        later()
        see(R.string.code_title).assertDoesNotExist()
        hold()
        see(R.string.code_title).assertExists()
        app.impose(TakeState.Done("a"))
        app.impose(TakeState.Recording(1))
        later()
        see(R.string.code_title).assertDoesNotExist()
        assertTrue(filming)
    }

    @Test fun afterFiveWrongCodesItSaysHowLongToWait() {
        app.stopCode.create("4826")
        repeat(5) { app.stopCode.attempt("0000") }
        open()
        app.impose(TakeState.Recording(0))
        hold()
        see(R.string.code_wait, "30 s").assertExists()
        type("4826")
        assertTrue("même le bon attend", filming)
        see(R.string.code_finger).assertExists()
    }

    private fun filmed(prove: suspend (String) -> Proof): ActivityController<MainActivity> {
        app.stopCode.create("4826")
        return open().also {
            it.get().stopping.prove = prove
            app.impose(TakeState.Recording(0))
            hold()
        }
    }

    private fun finger() {
        see(R.string.code_finger).performScrollTo().performClick()
        later()
    }

    /** L'interface d'Android peut tomber, question ouverte : la personne garde son code. */
    @Test fun aQuestionWithoutAnswerDoesNotBlockTheCode() {
        filmed { awaitCancellation() }
        type("4826")
        assertFalse(filming)
    }

    /** Demande de la personne après son essai du 29/12/2026 : l'empreinte d'abord, sans rien toucher de plus. */
    @Test fun theFingerIsAskedFirst() {
        var asked = 0
        filmed { asked++; Proof.GIVEN }
        assertEquals(1, asked)
        assertFalse("un appui long et le doigt suffisent", filming)
    }

    /** Doigt refusé, « Taper mon code », lecteur bloqué ou absent : le clavier est là, rien d'autre à toucher. */
    @Test fun aRefusedFingerLeavesTheCode() = codeAfter(Proof.REFUSED)
    @Test fun aBlockedReaderLeavesTheCode() = codeAfter(Proof.NO_FINGER)
    private fun codeAfter(answer: Proof) {
        filmed { answer }
        assertTrue("rien n'est arrêté", filming)
        type("4826")
        assertFalse(filming)
    }

    @Test fun aNewLongPressAsksForTheFingerAgain() {
        var asked = 0
        filmed { if (asked++ == 0) awaitCancellation() else Proof.GIVEN }
        finger()
        assertEquals("une seule question à la fois", 1, asked)
        see(R.string.code_back).performScrollTo().performClick()
        later()
        hold()
        assertFalse(filming)
    }

    @Test fun myFingerStopsAndARefusalDoesNot() {
        val answers = ArrayDeque(listOf(Proof.REFUSED, Proof.GIVEN))
        filmed { answers.removeFirst() }
        assertTrue(filming)
        finger()
        assertFalse(filming)
    }

    /** Téléphone plein pendant la question : « La vidéo continue » cacherait la vraie phrase. */
    @Test fun nothingSaysTheVideoGoesOnOnceItHasStopped() {
        val answer = CompletableDeferred<Proof>()
        var gone = false
        val window = filmed { try { answer.await() } finally { gone = true } }.get()
        app.impose(TakeState.Done("a", storageFull = true))
        later()
        assertTrue("la question n'a plus d'objet", gone)
        answer.complete(Proof.NO_FINGER)
        later()
        assertNull(window.said?.text)
    }

    /** Écran éteint en pleine question : Android l'annule. Ce message-là n'a pas à attendre le rallumage. */
    @Test fun aMessageDoesNotWaitForTheScreen() {
        val answer = CompletableDeferred<Proof>()
        val window = filmed { answer.await() }
        window.pause().stop()
        answer.complete(Proof.NO_FINGER)
        later()
        assertNull(window.get().said?.text)
    }

    /** Le clavier cache la phrase d'état : à lui de dire que l'image est coupée. */
    @Test fun theKeypadSaysWhatIsWrong() {
        app.stopCode.create("4826")
        open()
        app.impose(TakeState.Recording(0))
        hold()
        see(R.string.code_goes_on).assertExists()
        app.impose(TakeState.Recording(0, setOf(Problem.CAMERA_LOST)))
        later()
        see(R.string.code_goes_on).assertDoesNotExist()
        screen.onAllNodesWithText(app.getString(R.string.problem_camera)).assertCountEquals(2) // dessous, et dessus
    }

    /** Partage d'écran, enregistrement, applications récentes : les touches n'y paraissent pas. */
    @Test fun theKeypadCannotBeCaptured() {
        app.stopCode.create("4826")
        val window = open().get()
        fun secret() = window.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        app.impose(TakeState.Recording(0))
        hold()
        see(R.string.code_title).assertExists()
        assertTrue(secret())
        see(R.string.code_back).performScrollTo().performClick()
        see(R.string.code_title).assertDoesNotExist()
        assertFalse("l'écran Filmer, lui, se capture", secret())
    }

    /** Sans empreinte, n'importe qui poserait un code, et l'oublier serait sans remède. */
    @Test fun aPhoneWithoutFingerCannotHaveACode() {
        guard.setIsDeviceSecure(true)
        Shadow.extract<ShadowBiometricManager>(app.getSystemService(BiometricManager::class.java))
            .setCanAuthenticate(false)
        val window = open().get()
        window.chooseCode()
        later()
        assertFalse(window.choosingCode)
        see(R.string.code_no_finger).assertExists()
        app.stopCode.create("4826")
        window.removeCode()
        later()
        assertTrue("empreintes retirées après coup : le code reste", app.stopCode.exists.value)
        app.impose(TakeState.Recording(0))
        hold()
        assertTrue("rien n'est prouvé, rien ne s'arrête", filming)
        see(R.string.code_only).assertExists()
    }

    @Test fun aNewCodeIsTypedTwice() {
        val window = open().get()
        MainActivity::class.java.getDeclaredMethod("setChoosingCode", Boolean::class.java)
            .apply { isAccessible = true }.invoke(window, true)
        later()
        see(R.string.code_new).assertExists()
        type("482")
        see(R.string.code_new).assertExists()
        type("6")
        see(R.string.code_again).assertExists()
        type("4827")
        see(R.string.code_different).assertExists()
        assertFalse(app.stopCode.exists.value)
        type("4826")
        type("4826")
        assertTrue(app.stopCode.exists.value)
        assertFalse(window.choosingCode)
        assertEquals(Answer.GOOD, app.stopCode.attempt("4826"))
    }
}
