package org.temoin.essai

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Looper
import android.os.Vibrator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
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
import org.temoin.essai.quick.QuickActivity
import org.temoin.essai.quick.QuickButtons
import org.temoin.essai.take.TakeState
import java.time.Duration

/** La fenêtre rapide, téléphone verrouillé, dans un Android imité : ni vraie caméra, ni vrai écran verrouillé. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickActivityTest {
    private val app get() = RuntimeEnvironment.getApplication() as TemoinApp
    private val started get() = generateSequence { shadowOf(app).nextStartedService }.count()

    @Before fun phone() {
        System.setProperty("robolectric.createActivityContexts", "true") // une fenêtre a un écran, comme en vrai
        // La dernière est donnée d'office par un vrai téléphone.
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
    private fun open(intent: Intent) = Robolectric.buildActivity(QuickActivity::class.java, intent).setup()
    private val buzz get() = shadowOf(app.getSystemService(Vibrator::class.java)).milliseconds

    private fun impose(state: TakeState) = app.impose(state)

    /** Relecture du 28/12/2026 : au repos, la fenêtre se fermait d'elle-même avant de filmer, sans rien dire. */
    @Test fun theWindowStaysAndFilms() {
        val window = open(QuickActivity.film(app)).also { later(1_000) }.get()
        assertFalse("elle reste", window.isFinishing)
        assertTrue("${app.takes.state.value}", app.takes.state.value is TakeState.Starting)
        assertTrue("elle se montre téléphone verrouillé", app.takes.quick)
        assertEquals("une prise", 1, started)
    }

    @Test fun aSilentCameraIsToldWithoutTheScreen() {
        open(QuickActivity.film(app))
        later(2_000)
        assertEquals("trop tôt pour le dire", 0, buzz)
        later(4_000)
        assertEquals("vibration longue", 900, buzz)
    }

    /** Téléphone plein en pleine prise, dans la poche : elle s'est arrêtée toute seule, et cela se sent. */
    @Test fun aTakeStoppedByAFullPhoneIsFelt() {
        open(QuickActivity.film(app)).also { later(1_000) }
        impose(TakeState.Recording(0))
        assertEquals(150, buzz)
        app.takes.onProblem(Problem.STORAGE_FULL)
        assertEquals("ne filme plus", 900, buzz)
        app.ended()
    }

    @Test fun withoutTheCameraAllowedItSaysSo() {
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        open(QuickActivity.film(app)).also { later(1_000) }
        assertEquals("vibration longue", 900, buzz)
        assertEquals("rien n'est demandé", 0, started)
    }

    /** S5. Ce que l'autre application joint n'est jamais lu : piégé, il ferait tomber une prise en cours. */
    @Test fun theIconOpenedByAnotherApplicationDoesNotFilm() {
        val pretends = QuickActivity.film(app).setClassName(app, QuickButtons.ICON).putExtra("piège", 1)
        val window = open(pretends).also { later(6_000) }.get()
        assertEquals("aucune prise", 0, started)
        assertEquals(TakeState.Ready, app.takes.state.value)
        assertNull("demande oubliée", window.intent.extras)
    }

    /** S2 : la tuile ne doit pas servir à arrêter, téléphone verrouillé, une prise lancée dans Témoin. */
    @Test fun aTakeStartedInTemoinKeepsItsLock() {
        app.takes.ask(checkNotNull(app.takes.camera(Facing.BACK)), 0)
        val window = open(QuickActivity.film(app)).also { later(1_000) }.get()
        assertTrue("la fenêtre rapide s'efface", window.isFinishing)
        assertEquals(MainActivity::class.java.name, shadowOf(app).nextStartedActivity.component?.className)
        assertFalse(app.takes.quick)
    }

    @Test fun touchingItDuringATakeOfTemoinSaysItIsFilming() {
        app.takes.ask(checkNotNull(app.takes.camera(Facing.BACK)), 0)
        impose(TakeState.Recording(0))
        open(QuickActivity.film(app))
        assertEquals("vibration courte", 150, buzz)
        assertFalse(app.takes.quick)
    }

    @Test fun twoTouchesWhileThePreviousVideoEndsMakeOneTake() {
        impose(TakeState.Finishing())
        val window = open(QuickActivity.film(app))
        window.newIntent(QuickActivity.film(app))
        later(1_000)
        assertEquals("elle attend", TakeState.Finishing(), app.takes.state.value)
        impose(TakeState.Done("prise"))
        later(1_000)
        assertTrue("${app.takes.state.value}", app.takes.state.value is TakeState.Starting)
        impose(TakeState.Recording(0))
        later(10_000)
        assertEquals("ça filme : pas de vibration longue", 150, buzz)
        assertEquals("une prise", 1, started)
    }

    /** Une heure de vidéo met plus de cinq secondes à s'assembler. */
    @Test fun aLongEndDoesNotLoseTheTouch() {
        impose(TakeState.Finishing())
        open(QuickActivity.film(app))
        later(20_000)
        impose(TakeState.Done("prise"))
        later(1_000)
        assertTrue("${app.takes.state.value}", app.takes.state.value is TakeState.Starting)
    }

    @Test fun screenOffWhenIdleGivesTheLockScreenBack() {
        shadowOf(app.getSystemService(CameraManager::class.java)).removeCamera("0") // rien ne part
        val window = open(QuickActivity.show(app).setAction("org.temoin.essai.FILMER")).also { later(1_000) }
        assertFalse(window.get().isFinishing)
        window.pause().stop()
        assertTrue(window.get().isFinishing)
    }

    @Test fun screenOffDuringATakeKeepsTheWindow() {
        val window = open(QuickActivity.film(app)).also { later(1_000) }
        window.pause().stop()
        assertFalse(window.get().isFinishing)
    }
}
