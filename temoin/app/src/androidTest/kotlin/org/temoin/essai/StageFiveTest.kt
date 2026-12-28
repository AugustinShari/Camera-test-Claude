package org.temoin.essai

import android.app.KeyguardManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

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

    private fun type(code: String) {
        device.executeShellCommand("input text $code")
        device.executeShellCommand("input keyevent 66")
        Thread.sleep(2_000)
    }

    @Test fun tileWhileLocked() {
        phone.open()
        device.pressHome()
        repeat(5) { n ->
            lock()
            device.executeShellCommand("cmd statusbar expand-settings")
            val tile = phone.need(By.text("Filmer"))
            if (n == 0) phone.photo("1-volet")
            val asked = SystemClock.elapsedRealtime()
            tile.click()
            val stop = phone.need(By.descStartsWith("Arrêter la vidéo"))
            phone.ask("DEPART ${SystemClock.elapsedRealtime() - asked}")
            phone.ask("BOUTON ${stop.visibleCenter.x} ${stop.visibleCenter.y}")
            assertTrue("toujours verrouillé", guard.isKeyguardLocked)
            Thread.sleep(3_000)
            if (n == 0) phone.photo("2-filme-verrouille")
            stop.click(1_500)
            phone.need(By.textStartsWith("Dernière vidéo"), 30_000)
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
        assertFalse("l'écran verrouillé est revenu", phone.sees(By.desc("Filmer")))
        phone.photo("6-ecran-verrouille")
    }

    /** Réglages, « Bouton rapide » : crée l'icône à donner à une touche. Le code est tapé d'abord. */
    @Test fun makeIcon() {
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        Thread.sleep(1_500)
        type("1234")
        phone.open()
        phone.need(By.text("Réglages")).click()
        phone.reach(By.text("Choisir mon bouton")).click()
        phone.need(By.text("Volet rapide"))
        phone.photo("7-bouton-rapide")
        phone.reach(By.text("Créer l'icône « Filmer »")).click()
        phone.need(By.text("L'icône « Filmer » existe"))
        phone.photo("8-icone")
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component?.className
        assertEquals("« Ouvrir », après une mise à jour, ne doit pas filmer", MainActivity::class.java.name, open)
    }
}
