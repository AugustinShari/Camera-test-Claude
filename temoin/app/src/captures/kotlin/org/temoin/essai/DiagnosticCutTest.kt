package org.temoin.essai

import android.Manifest
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.runBlocking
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
import org.temoin.contrat.Names
import java.io.File
import java.time.Duration
import java.time.LocalDateTime

/** Couper le diagnostic : dans la version définitive seulement (-Pdefinitif), et toujours possible de le rallumer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w411dp-h891dp")
class DiagnosticCutTest {
    @get:Rule val screen = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as TemoinApp

    @Before fun phone() {
        System.setProperty("robolectric.createActivityContexts", "true")
        app.known()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.HIDE_OVERLAY_WINDOWS,
        )
        File(app.filesDir, "prises/$take").apply { mkdirs() }.resolve(Names.video(take)).writeText("vidéo")
        window = Robolectric.buildActivity(MainActivity::class.java, Intent("SETTINGS")).setup().get()
        later()
    }

    private val take = Names.take(LocalDateTime.of(2026, 12, 25, 9, 0))
    private lateinit var window: MainActivity

    private fun later() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    private fun see(text: Int) = screen.onNodeWithText(app.getString(text))
    private fun touch(text: Int) = see(text).performScrollTo().performClick().also { later() }

    /** Une version d'essai sert à comprendre les pannes : elle le garde toujours. */
    @Test fun onlyTheFinalVersionCutsIt() {
        see(R.string.share_diagnostic).assertExists()
        if (BuildConfig.DEFINITIF) see(R.string.diagnostic_cut).assertExists()
        else see(R.string.diagnostic_cut).assertDoesNotExist()
    }

    @Test fun cutThenOnAgain() {
        if (BuildConfig.DEFINITIF) touch(R.string.diagnostic_cut) else app.keepDiagnostic(false)
        app.diagnostics.flush()
        assertEquals(0, app.diagnostics.files().size)
        see(R.string.share_diagnostic).assertDoesNotExist()
        touch(R.string.diagnostic_again)
        app.diagnostics.flush()
        assertTrue("Témoin ${BuildConfig.VERSION_NAME}" in app.diagnostics.files().single().readText())
        see(R.string.share_diagnostic).assertExists()
    }

    /** Le fichier préparé pour un partage est une copie : elle part avec le reste. */
    @Test fun theSharedCopyIsErasedToo() {
        val copy = File(app.cacheDir, "partage")
        runBlocking { window.readDiagnostic() }
        assertTrue(copy.list()!!.isNotEmpty())
        window.keepDiagnostic(false)
        until { !copy.exists() }
        assertFalse(copy.exists())
    }

    /** « Mes vidéos » propose aussi le diagnostic de chaque vidéo : coupé, il n'y a plus rien à partager. */
    @Test fun aVideoNoLongerOffersIt() {
        val videos = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        later()
        see(R.string.videos).performClick()
        until { screen.onAllNodesWithText(app.getString(R.string.delete)).fetchSemanticsNodes().isNotEmpty() }
        val offers = screen.onAllNodesWithText(app.getString(R.string.share_diagnostic))
        offers.assertCountEquals(2) // celui de la vidéo, et celui de Réglages, resté ouvert derrière
        videos.get().keepDiagnostic(false)
        later()
        see(R.string.delete).assertExists()
        offers.assertCountEquals(0)
    }

    /** Le disque travaille à part, en vrai temps. */
    private fun until(done: () -> Boolean) = repeat(200) {
        if (done()) return@repeat
        Thread.sleep(20)
        later()
    }

    /** Les deux versions vivent côte à côte : ni le même identifiant, ni le même nom. */
    @Test fun eachVersionHasItsIdentity() {
        val (id, name) = if (BuildConfig.DEFINITIF) "org.temoin" to "Témoin" else "org.temoin.essai" to "Témoin essai"
        assertEquals(id, app.packageName)
        assertEquals(name, app.getString(R.string.app_name))
        if (!BuildConfig.DEFINITIF) return
        assertTrue("au-dessus de la 0.9.1, numéro 14", BuildConfig.VERSION_CODE > 14)
        assertTrue(app.getString(R.string.installer_page).endsWith("/releases/latest"))
        assertTrue(app.getString(R.string.version, "1.0").startsWith("Version 1.0,"))
    }
}
