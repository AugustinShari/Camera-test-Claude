package org.temoin

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Ce qu'une autre app, ou quelqu'un qui tient le téléphone, pourrait tenter. Hors appareil, avec le vrai code d'Android. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HardeningTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val s = Settings(ctx).apply { stopPin = "4826"; duressPin = "9137"; profile = "x" }
    @After fun clean() { RecorderState.unhide(ctx); CodeGuard.succeeded(ctx); CodeGuard.forget() }

    private fun open(i: Intent): String? {
        shadowOf(ctx).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.HIDE_OVERLAY_WINDOWS)
        while (shadowOf(ctx).nextStartedService != null) { /* demandes précédentes */ }
        val c = Robolectric.buildActivity(MainActivity::class.java, i).create()
        return shadowOf(ctx).nextStartedService?.action.also { c.destroy() }
    }

    /** L'écran principal est ouvert à toutes les apps : seule une demande venue de Témoin fait filmer. */
    @Test fun anotherAppCannotStartFilming() {
        assertEquals(RecorderService.ACTION_RECORD, open(MainActivity.recordIntent(ctx)))
        val action = Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_RECORD)
        assertNull(open(Intent(action))); assertNull(open(Intent(action).putExtra("jeton", "0".repeat(32)))); assertNull(open(Intent(action).putExtra("jeton", "")))
        assertEquals(s.triggerToken, Settings(ctx).triggerToken); assertEquals(32, s.triggerToken.length)
        assertTrue("plus aucune app ne trouve cette action", ctx.packageManager.queryIntentActivities(Intent(MainActivity.ACTION_RECORD), 0).isEmpty())
    }

    /** Raccourci posé par une version plus ancienne : il passe désormais par le relais, sans quoi il ne filmerait plus. */
    @Test fun anOldHomeScreenShortcutStillWorks() {
        val sm = ctx.getSystemService(ShortcutManager::class.java)
        shadowOf(sm).setIsRequestPinShortcutSupported(true)
        sm.requestPinShortcut(ShortcutInfo.Builder(ctx, "filmer-ecran-accueil").setShortLabel("Filmer").setIntent(Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_RECORD)).build(), null)
        Triggers.refreshShortcut(ctx)
        assertEquals(QuickRecordActivity::class.java.name, sm.pinnedShortcuts.single().intent!!.component!!.className)
    }

    /** Cinq essais, puis une attente qui s'allonge, même en fermant l'app. Le code de contrainte ne permet pas de recommencer sans fin. */
    @Test fun codesCannotBeGuessedByTrying() {
        val right = { p: String -> if (p == "4826" || p == "9137") null else "Code incorrect" }
        repeat(4) { assertEquals("Code incorrect", CodeGuard.attempt(ctx, "000$it", right)) }; assertNull(CodeGuard.attempt(ctx, "9137", right))
        assertEquals("Code incorrect", CodeGuard.attempt(ctx, "0004", right)); assertEquals(30, CodeGuard.waitS(ctx))
        assertTrue(CodeGuard.attempt(ctx, "4826", right)!!.startsWith("Trop d'essais")); CodeGuard.forget(); assertEquals(30, CodeGuard.waitS(ctx))
        val now = android.os.SystemClock.elapsedRealtime() + 31_000; assertEquals(0, CodeGuard.waitS(ctx, now)); CodeGuard.failed(ctx, now); assertEquals(60, CodeGuard.waitS(ctx, now))
        repeat(40) { CodeGuard.failed(ctx, now) }; assertEquals(300, CodeGuard.waitS(ctx, now))
        CodeGuard.succeeded(ctx); assertNull(CodeGuard.attempt(ctx, "4826", right)); assertEquals("Code incorrect", CodeGuard.attempt(ctx, "0000", right))
    }

    /** L'attente est comptée depuis le dernier essai, même si l'app a été fermée : trois jours plus tard, le bon code (ou celui de contrainte) passe du premier coup. */
    @Test fun anOldWaitIsNotServedAgain() {
        val now = android.os.SystemClock.elapsedRealtime(); repeat(9) { CodeGuard.failed(ctx, now) }
        CodeGuard.forget(); assertEquals(200, CodeGuard.waitS(ctx, now + 100_000)); CodeGuard.forget(); assertEquals(0, CodeGuard.waitS(ctx, now + 3 * 86_400_000L))
        // Téléphone redémarré : l'attente repart du démarrage, sans pouvoir être sautée ni durer davantage.
        android.provider.Settings.Global.putInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 42)
        CodeGuard.forget(); assertEquals(290, CodeGuard.waitS(ctx, 10_000)); CodeGuard.forget(); assertEquals(0, CodeGuard.waitS(ctx, 300_000))
    }

    /** Vidéos « effacées » sous la contrainte : fermer l'app ne doit pas les faire revenir. Le vrai code d'arrêt, si. */
    @Test fun whatWasRemovedUnderDuressStaysHidden() {
        RecorderState.hide(ctx, "2026-12-22_10-00-00", mapOf("pc" to 2), now = true); RecorderState.hide(ctx, "2026-12-22_11-00-00", mapOf("pc" to 0), now = false)
        assertEquals(setOf("2026-12-22_10-00-00"), RecorderState.hidden.value.keys)
        RecorderState.hidden.value = emptyMap(); RecorderState.loadHidden(ctx) // l'app est rouverte
        assertEquals(mapOf("2026-12-22_10-00-00" to mapOf("pc" to 2), "2026-12-22_11-00-00" to mapOf("pc" to 0)), RecorderState.hidden.value)
        RecorderState.unhide(ctx); RecorderState.loadHidden(ctx); assertTrue(RecorderState.hidden.value.isEmpty())
    }
}
