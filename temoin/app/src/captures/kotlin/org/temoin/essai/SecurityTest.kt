package org.temoin.essai

import android.Manifest
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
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
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowToast
import org.temoin.PairingCode
import org.temoin.contrat.Journal
import org.temoin.essai.take.Library
import org.temoin.essai.take.TakeState
import org.temoin.essai.take.Unfinished
import org.temoin.essai.take.Video
import org.temoin.essai.take.Whereabouts
import org.temoin.essai.ui.Place
import org.temoin.essai.ui.onScreen
import java.io.File
import java.time.Duration
import java.time.LocalDateTime

/** Relecture de sécurité du 28/12/2026, côté téléphone, dans un Android imité. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecurityTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as TemoinApp
    private val silent = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) = Unit
    }

    @Before fun phone() {
        System.setProperty("robolectric.createActivityContexts", "true")
        app.known()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.HIDE_OVERLAY_WINDOWS,
        )
    }

    private fun open(action: String) =
        Robolectric.buildActivity(MainActivity::class.java, Intent(action)).setup()
            .also { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)) }

    /** Une autre application ouvrait Témoin sur le lecteur de carré : un faux carré, et tout partait ailleurs. */
    @Test fun anotherApplicationCannotOpenTheCodeReader() {
        open("SCAN")
        screen.onNodeWithText(app.getString(R.string.scan_text)).assertDoesNotExist()
        open("SETTINGS")
        screen.onNodeWithText(app.getString(R.string.computer)).assertExists()
    }

    /** Prise lancée par la tuile, Témoin resté sur un autre écran : on la voit, avec de quoi l'arrêter. */
    @Test fun aTakeStartedElsewhereIsAlwaysShown() {
        open("SETTINGS")
        app.impose(TakeState.Recording(0))
        screen.onNodeWithText(app.getString(R.string.computer)).assertDoesNotExist()
        screen.onNodeWithContentDescription("Arrêter la vidéo", substring = true).assertExists()
    }

    private fun code(seed: Char) = PairingCode("temoin", "secret", List(32) { "$seed$seed" }.joinToString(":"),
        listOf("https://192.168.1.2:8443"))

    @Test fun anotherComputerIsNeverLinkedWithoutAsking() {
        val window = open("SETTINGS").get()
        app.sending.link(code('A'))
        val mine = app.sending.computer
        window.link(code('B'))
        assertEquals("rien n'a changé", mine, app.sending.computer)
        assertEquals(code('B').fingerprint, window.stranger?.fingerprint)
        window.replace(false)
        assertEquals(mine, app.sending.computer)
        window.link(code('A'))
        assertEquals("le même se relit sans question", null, window.stranger)
        val alike = code('A').run { PairingCode(user, password, fingerprint.dropLast(2) + "00", urls) }
        window.link(alike)
        assertEquals("presque la même identité : un autre", alike.fingerprint, window.stranger?.fingerprint)
        app.sending.unlink()
    }

    /** Quelques secondes de téléphone emprunté : pas même le premier ordinateur, ni une fausse adresse du sien. */
    @Test fun noComputerIsLinkedWithoutTheFingerprint() {
        val window = open("SETTINGS").get()
        app.sending.unlink()
        val lock: ShadowBiometricManager = Shadow.extract(app.getSystemService(BiometricManager::class.java))
        val phone = shadowOf(app.getSystemService(KeyguardManager::class.java))
        phone.setIsDeviceSecure(false)
        window.link(code('A'))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("sans verrouillage, rien à demander", app.sending.linked)
        phone.setIsDeviceSecure(true)
        for (ready in listOf(true, false)) { // faux : lecteur bloqué après cinq mauvais doigts
            lock.setCanAuthenticate(ready)
            app.sending.link(code('A'))
            window.unlink()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("retirer attend l'empreinte, lecteur prêt : $ready", app.sending.linked)
            app.sending.unlink()
            window.link(code('A'))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("relier attend l'empreinte, lecteur prêt : $ready", app.sending.linked)
        }
    }

    /** Un message d'Android se poserait sur le bouton rouge : Android 11 refuserait alors de filmer. */
    @Test fun whatTemoinSaysNeverCoversTheButton() {
        val window = open("SETTINGS").get()
        window.playFailed(Video("a", LocalDateTime.now(), File("a"), 0), "essai")
        screen.onNodeWithText(app.getString(R.string.play_failed)).assertExists()
        assertEquals(null, ShadowToast.getLatestToast())
        screen.mainClock.advanceTimeBy(5_000)
        screen.onNodeWithText(app.getString(R.string.play_failed)).assertDoesNotExist()
    }

    /** La question restait en mémoire, et prenait plus tard la place d'un autre écran. */
    @Test fun anUnansweredQuestionIsForgotten() {
        val window = open("SETTINGS").get()
        app.sending.link(code('A'))
        screen.onNodeWithText(app.getString(R.string.computer_link)).assertDoesNotExist()
        window.link(code('B'))
        window.wanted = Place.VIDEOS
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        screen.onNodeWithText(app.getString(R.string.link_other)).assertDoesNotExist()
        assertEquals(null, window.stranger)
        app.sending.unlink()
    }

    /** Revenu à l'écran pendant une prise lancée par la tuile, le lecteur de carré lui prenait la caméra. */
    @Test fun theCodeReaderLeavesTheCameraToTheTake() {
        var filming = false
        val said = ArrayList<String>()
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        owner.lifecycle.addObserver(onScreen({ !filming }, { said += "prend" }, { said += "lâche" }))
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        filming = true
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        assertEquals(listOf("prend", "lâche"), said)
        filming = false
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        assertEquals("prend", said.last())
    }

    /** Une fenêtre percée d'un trou, posée devant : ce que l'on touche à travers ne doit pas arriver à Témoin. */
    @Test fun nothingIsTouchedBehindAnotherWindow() {
        val window = open(Intent.ACTION_MAIN)
        var touched = 0
        (window.get().window.decorView as ViewGroup).addView(
            View(window.get()).apply { setOnTouchListener { _, _ -> true.also { touched++ } } },
        )
        shadowOf(Looper.getMainLooper()).idle()
        fun touch() {
            for (what in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                window.get().dispatchTouchEvent(MotionEvent.obtain(0, 0, what, 50f, 50f, 0))
            }
        }
        touch()
        assertTrue("devant, elle répond", touched > 0)
        window.pause()
        touched = 0
        touch()
        assertEquals("derrière une autre, elle ne répond pas", 0, touched)
    }

    /** Seul Témoin parle à ses récepteurs d'avis ; sans Google, le sien est fermé. */
    @Test fun noticesAreClosedToOtherApplications() {
        val p = app.packageManager
        val all = PackageManager.GET_RECEIVERS or PackageManager.MATCH_DISABLED_COMPONENTS
        val receivers = p.getPackageInfo(app.packageName, all).receivers!!
        val inside = receivers.single { it.name.endsWith("MessagingReceiverImpl") }
        assertFalse(inside.exported)
        val google = receivers.single { it.name.endsWith("FirebaseReceiver") }
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            p.getComponentEnabledSetting(ComponentName(app.packageName, google.name)))
    }

    private fun take(root: File, name: String, receipt: String) = File(root, name).apply {
        mkdirs()
        File(this, "$name.mp4").writeBytes(ByteArray(10))
        File(this, "arrivees.txt").writeText("$receipt\n")
    }

    /** Ordinateur remplacé : les anciennes vidéos ne sont pas chez le nouveau, et l'écran disait le contraire. */
    @Test fun aNewComputerDoesNotKeepOldVideosSafe() {
        val root = File(app.cacheDir, "prises").apply { mkdirs() }
        val name = "2026-12-25_10-00-00_abcdefgh"
        take(root, name, "vieux\ttout")
        var computer: String? = "vieux"
        val library = Library(root, "essai", silent, { computer })
        assertEquals(Whereabouts.SAFE, library.where(name))
        computer = "neuf"
        assertEquals(Whereabouts.PHONE_ONLY, library.where(name))
        assertFalse("sans être renvoyée d'office", library.waiting())
        computer = null
        assertEquals("retiré, sans être remplacé", Whereabouts.SAFE, library.where(name))
    }

    /** Trois essais ont fait tomber Témoin : il ne recommence plus à chaque ouverture, et la prise reste visible. */
    @Test fun aTakeTooLongForTheMemoryStopsBeingTried() {
        val root = File(app.cacheDir, "longues").apply { mkdirs() }
        val dir = File(root, "2026-12-25_11-00-00_abcdefgh")
        File(dir, "morceaux").mkdirs()
        File(dir, "morceaux/seg_000001.mp4").writeBytes(ByteArray(10))
        File(dir, "assemblage.txt").writeText("essai\t3")
        val library = Library(root, "essai", silent, { null })
        library.recover { null }
        assertEquals("pas de quatrième essai", "essai\t3", File(dir, "assemblage.txt").readText())
        assertEquals(Unfinished.TOO_LONG, library.videos(null).single().unfinished)
        assertTrue(library.unfinished(null))
        assertEquals("celle que l'on filme n'en est pas une", emptyList<Any>(), library.videos(dir.name))
        File(dir, "assemblage.txt").writeText("version d'avant\t3")
        library.recover { null }
        assertFalse("nouvelle version, nouvel essai", File(dir, "assemblage.txt").exists())
    }
}
