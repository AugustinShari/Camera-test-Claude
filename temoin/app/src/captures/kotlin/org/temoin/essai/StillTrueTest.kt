package org.temoin.essai

import android.Manifest
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Looper
import android.os.Vibrator
import android.provider.Settings
import android.view.MotionEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.temoin.capture.Problem
import org.temoin.contrat.Journal
import org.temoin.essai.take.Failure
import org.temoin.essai.take.TakeController
import org.temoin.essai.take.TakeState
import org.temoin.essai.take.Video
import org.temoin.media.SegmentMuxer
import java.io.File
import java.nio.ByteBuffer
import java.time.Duration
import java.time.LocalDateTime

/** Quatrième relecture de sécurité : ce que Témoin dit est encore vrai. Android imité, sans vraie caméra. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StillTrueTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as TemoinApp
    private val take = "2026-12-28_10-00-00_abcdefgh"

    @Before fun phone() {
        System.setProperty("robolectric.createActivityContexts", "true")
        app.known()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.HIDE_OVERLAY_WINDOWS,
        )
    }

    private fun later(ms: Long = 500) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun open() = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        .also { later() }

    private fun see(text: Int) = screen.onNodeWithText(app.getString(text))

    /** Une vidéo sur ce téléphone, et sa ligne dans « Mes vidéos ». */
    private fun video(name: String = take): Video {
        val dir = app.takes.library.folder(name).apply { mkdirs() }
        val file = File(dir, "$name.mp4").apply { writeBytes(ByteArray(10)) }
        return Video(name, LocalDateTime.now(), file, 0)
    }

    /** Micro refusé, ou donné « cette fois » : jamais redemandé, et toutes les vidéos suivantes étaient muettes. */
    @Test fun theMicrophoneIsAskedAgainAndItsAbsenceIsSaid() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val window = open()
        val asked = shadowOf(window.get()).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), asked.requestedPermissions.toList())
        see(R.string.before_no_sound).assertExists()
        window.pause().stop().restart().start().resume()
        assertTrue("une fois par ouverture", asked === shadowOf(window.get()).lastRequestedPermission)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        window.pause().stop().restart().start().resume()
        later()
        see(R.string.before_no_sound).assertDoesNotExist()
    }

    /** Choix de la personne, 01/01/2027 : l'alerte se touche, et mène là où elle se répare. */
    @Test fun touchingAnAlertLeadsToItsRepair() {
        val window = open()
        see(R.string.no_computer).performClick()
        later()
        see(R.string.computer_link).assertExists()
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        window.get().onBackPressedDispatcher.onBackPressed()
        window.pause().stop().restart().start().resume()
        later()
        while (shadowOf(window.get()).nextStartedActivity != null) Unit
        see(R.string.before_no_sound).performClick()
        later()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(window.get()).nextStartedActivity?.action)
    }

    /** Lancée dans Témoin, écran éteint, téléphone en poche : l'arrêt faute de place se sent aussi. */
    @Test fun aFullPhoneIsFeltWhereverTheTakeBegan() {
        val buzz = shadowOf(app.getSystemService(Vibrator::class.java))
        open()
        app.takes.onProblem(Problem.STORAGE_FULL)
        assertEquals("rien n'est filmé, rien à dire", 0, buzz.milliseconds)
        app.impose(TakeState.Recording(0))
        app.takes.onProblem(Problem.STORAGE_FULL)
        assertEquals(900, buzz.milliseconds)
    }

    /** « J'ai touché Filmer et rien n'est parti » : le toucher est-il arrivé jusqu'à Témoin ? (essai du 29/12/2026) */
    @Test fun theFirstTouchOfEachOpeningIsWrittenDown() {
        val window = open()
        fun touch() = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1f, 1f, 0)
            .let { window.get().dispatchTouchEvent(it); it.recycle() }
        fun written(): Int {
            app.diagnostics.flush()
            return checkNotNull(app.filesDir.resolve("diagnostics").listFiles()).flatMap { it.readLines() }
                .count { "| écran | premier toucher" in it }
        }
        assertEquals(0, written())
        repeat(3) { touch() }
        assertEquals("une ligne par ouverture, pas une par toucher", 1, written())
        window.pause().stop().restart().start().resume()
        touch()
        assertEquals(2, written())
    }

    /** « Envoi en cours, gardez le téléphone allumé » restait, pour une vidéo que la personne venait de supprimer. */
    @Test fun aDeletedVideoIsNoLongerSpokenOf() {
        open()
        for ((state, unmade) in listOf(
            TakeState.Done(take) to null, TakeState.Failed(Failure.FILE) to take,
            TakeState.Failed(Failure.ROOM) to take, TakeState.Failed(Failure.STORAGE_FULL) to null,
        )) {
            TakeController::class.java.getDeclaredField("unmade").apply { isAccessible = true }.set(app.takes, unmade)
            app.impose(state)
            val other = video("2026-12-27_10-00-00_abcdefgh")
            assertEquals(1, app.takes.delete(listOf(other)))
            val room = state == TakeState.Failed(Failure.STORAGE_FULL) // une autre vidéo fait aussi de la place
            assertEquals("une autre vidéo", if (room) TakeState.Ready else state, app.takes.state.value)
            app.impose(state)
            assertEquals(1, app.takes.delete(listOf(video())))
            assertEquals("$state", TakeState.Ready, app.takes.state.value)
        }
    }

    /** « Rouvrez Témoin, puis recommencez » : lu, puis rouvert, l'écran ne le demande plus. */
    @Test fun reopenedItNoLongerAsksToBeReopened() {
        val window = open()
        window.pause().stop()
        app.impose(TakeState.Failed(Failure.ANDROID_REFUSED))
        window.restart().start().resume()
        assertTrue("pas encore lu", app.takes.state.value is TakeState.Failed)
        window.pause().stop().restart().start().resume()
        assertEquals(TakeState.Ready, app.takes.state.value)
    }

    /** Images refusées tant que le son n'est pas prêt : « ça filme » attend la première image vraiment écrite. */
    @Test fun anImageThatIsNotWrittenIsNotAnnounced() {
        val quiet = object : Journal { override fun note(topic: String, text: String, error: Throwable?) = Unit }
        val dir = File(app.cacheDir, "morceaux").apply { mkdirs() }
        val muxer = SegmentMuxer(dir, 2_000_000, 0, true, quiet) {}
        muxer.setVideoFormat(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 320, 180))
        val info = MediaCodec.BufferInfo().apply { set(0, 4, 33_333, MediaCodec.BUFFER_FLAG_KEY_FRAME) }
        assertFalse(muxer.writeVideo(ByteBuffer.allocate(4), info))
        assertEquals(0, dir.list()!!.size)
    }
}
