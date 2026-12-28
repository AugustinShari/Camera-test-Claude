package org.temoin.essai

import android.app.KeyguardManager
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiObject2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.temoin.capture.Problem
import org.temoin.essai.take.TakeState

/** Étape 5 comme la ferait une personne : téléphone verrouillé par un code, un geste, et ça filme. */
@RunWith(AndroidJUnit4::class)
class StageFiveTest {
    private val phone = PhoneRobot(InstrumentationRegistry.getArguments().getString("nom") ?: "rapide")
    private val device = phone.device
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val guard = context.getSystemService(KeyguardManager::class.java)

    private fun lock() {
        device.sleep()
        Thread.sleep(1_500)
        device.wakeUp()
        Thread.sleep(1_000)
        assertTrue("téléphone verrouillé", guard.isKeyguardLocked)
    }

    private fun unlock() {
        device.wakeUp()
        device.executeShellCommand("cmd statusbar collapse")
        device.executeShellCommand("wm dismiss-keyguard")
        Thread.sleep(1_500)
        if (guard.isKeyguardLocked) type("1234")
        assertFalse("téléphone déverrouillé", guard.isKeyguardLocked)
    }

    private fun type(code: String) {
        device.executeShellCommand("input text $code")
        device.executeShellCommand("input keyevent 66")
        Thread.sleep(2_000)
    }

    /** La tuile, volet ouvert. Le banc l'a mise en première page. */
    private fun tile(): UiObject2 {
        device.executeShellCommand("cmd statusbar expand-settings")
        val tile = By.pkg("com.android.systemui").descStartsWith("Filmer")
        phone.need(tile)
        Thread.sleep(1_500) // le volet descend encore : touché trop tôt, il ne répond pas
        return phone.need(tile)
    }

    private fun stop() {
        phone.need(By.descStartsWith("Arrêter la vidéo")).click(1_500)
        phone.need(By.textStartsWith("Dernière vidéo"), 30_000)
    }

    @Test fun tileWhileLocked() {
        phone.open()
        device.pressHome()
        repeat(5) { n ->
            lock()
            val tile = tile()
            if (n == 0) phone.photo("1-volet")
            val asked = SystemClock.elapsedRealtime()
            tile.click()
            val stop = phone.need(By.descStartsWith("Arrêter la vidéo"))
            phone.ask("DEPART ${SystemClock.elapsedRealtime() - asked}")
            phone.ask("BOUTON ${stop.visibleCenter.x} ${stop.visibleCenter.y}")
            assertTrue("toujours verrouillé", guard.isKeyguardLocked)
            Thread.sleep(3_000)
            if (n == 0) phone.photo("2-filme-verrouille")
            stop()
        }
        phone.photo("3-pret-a-refilmer")
        for (way in listOf("Mes vidéos", "Réglages")) {
            phone.need(By.text(way)).click()
            Thread.sleep(2_500)
            phone.photo("4-code-demande")
            assertTrue("le code est demandé", guard.isKeyguardLocked)
            assertFalse("rien à voir avant lui", phone.sees(By.text("Lire")) || phone.sees(By.text("Mon ordinateur")))
            device.pressBack()
            Thread.sleep(1_000)
            if (!phone.sees(By.text(way))) device.pressBack()
        }
        phone.need(By.text("Mes vidéos")).click()
        Thread.sleep(2_000)
        type("1234")
        phone.need(By.textStartsWith("Lire")) // le code tapé, la liste s'ouvre bien
        phone.photo("5-code-tape")
        device.pressHome()
        lock()
        phone.photo("6-ecran-verrouille")
        // Cherché dans Témoin seulement : la tuile dit aussi « Filmer ».
        assertFalse("l'écran verrouillé est revenu", phone.sees(By.pkg(context.packageName)))
    }

    /** Le vrai geste : l'icône touchée sur l'écran d'accueil, téléphone déverrouillé. */
    @Test fun theIconTouchedByThePersonFilms() {
        unlock()
        device.pressHome()
        Thread.sleep(1_500)
        val (x, h) = device.displayWidth / 2 to device.displayHeight
        device.swipe(x, h * 8 / 10, x, h / 10, 15)
        Thread.sleep(2_000)
        phone.reach(By.text("Filmer")).click()
        phone.need(By.descStartsWith("Arrêter la vidéo"))
        stop()
    }

    /** S2, relecture du 28/12/2026 : la tuile laissait arrêter, téléphone verrouillé, une prise lancée dans Témoin. */
    @Test fun aTakeStartedInTemoinKeepsItsLock() {
        unlock()
        phone.open()
        phone.need(By.desc("Filmer")).click()
        phone.need(By.descStartsWith("Arrêter la vidéo"))
        lock()
        tile().click()
        Thread.sleep(4_000)
        phone.photo("9-prise-de-temoin")
        assertFalse("rien pour l'arrêter", phone.sees(By.descStartsWith("Arrêter la vidéo")))
        assertTrue("toujours verrouillé", guard.isKeyguardLocked)
        assertTrue("elle continue", phone.app.takes.state.value is TakeState.Recording)
        unlock()
        stop()
    }

    /**
     * Témoin quitté sur « Relier mon ordinateur », prise lancée par la tuile, puis Témoin rouvert : le lecteur de carré
     * reprenait la caméra, et l'image se coupait deux secondes.
     */
    @Test fun comingBackToTheCodeReaderDoesNotCutTheTake() {
        unlock()
        phone.open()
        phone.need(By.text("Réglages")).click()
        phone.reach(By.text(context.getString(R.string.computer_link))).click()
        phone.need(By.text(context.getString(R.string.scan_text)))
        Thread.sleep(4_000) // l'image du lecteur
        device.pressHome()
        tile().click()
        phone.need(By.descStartsWith("Arrêter la vidéo"))
        Thread.sleep(3_000)
        val window = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        context.startActivity(window.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val end = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < end) {
            val state = phone.app.takes.state.value as TakeState.Recording
            assertFalse("image coupée : $state", Problem.CAMERA_LOST in state.problems)
            Thread.sleep(50)
        }
        stop()
    }

    /** Réglages, « Bouton rapide » : crée l'icône à donner à une touche. Le code est tapé d'abord. */
    @Test fun makeIcon() {
        unlock()
        phone.open()
        phone.need(By.text("Réglages")).click()
        phone.reach(By.text("Choisir mon bouton")).click()
        phone.need(By.text("Volet rapide"))
        phone.photo("7-bouton-rapide")
        phone.reach(By.text(context.getString(R.string.quick_icon_add))).click()
        phone.need(By.text(context.getString(R.string.quick_icon_ready)))
        phone.photo("8-icone")
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component?.className
        assertEquals("« Ouvrir », après une mise à jour, ne doit pas filmer", MainActivity::class.java.name, open)
    }
}
