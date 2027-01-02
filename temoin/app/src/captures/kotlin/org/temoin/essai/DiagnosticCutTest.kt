package org.temoin.essai

import android.Manifest
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import java.time.Duration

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
        Robolectric.buildActivity(MainActivity::class.java, Intent("SETTINGS")).setup()
        later()
    }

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
