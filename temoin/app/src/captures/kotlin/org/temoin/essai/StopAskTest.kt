package org.temoin.essai

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.temoin.essai.quick.QuickActivity
import org.temoin.essai.stop.Answer
import org.temoin.essai.stop.fingerUnusable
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
        see(R.string.code_wait, "${app.stopCode.waitSeconds()} s").assertExists()
        type("4826")
        assertTrue("même le bon attend", filming)
        see(R.string.code_finger).assertExists()
    }

    /** Sans verrouillage, n'importe qui poserait un code, et l'oublier serait sans remède. */
    @Test fun aPhoneWithoutLockCannotHaveACode() {
        guard.setIsDeviceSecure(false)
        val window = open().get()
        window.chooseCode()
        later()
        assertFalse(window.choosingCode)
        see(R.string.code_no_lock).assertExists()
        app.stopCode.create("4826")
        window.removeCode()
        later()
        assertTrue("verrouillage retiré après coup : le code reste", app.stopCode.exists.value)
        app.impose(TakeState.Recording(0))
        hold()
        see(R.string.code_finger).performScrollTo().performClick()
        later()
        assertTrue("rien n'est prouvé, rien ne s'arrête", filming)
        see(R.string.code_only).assertExists()
    }

    /** Le code du téléphone ne remplace l'empreinte que si le lecteur ne peut pas servir, jamais pour un refus. */
    @Test fun thePhoneCodeOnlyReplacesABlockedReader() {
        val blocked = listOf(1, 7, 9, 11, 12)
        for (error in 1..15) assertEquals("erreur $error", error in blocked, fingerUnusable(error))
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
