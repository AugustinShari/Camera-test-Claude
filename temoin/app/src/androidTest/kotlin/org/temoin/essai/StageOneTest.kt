package org.temoin.essai

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Étape 1 comme la ferait une personne : filmer, éteindre l'écran, arrêter, relire. Lancé par outils/banc/temoin.py,
 * qui couche le téléphone virtuel entre deux passages puis examine les vidéos.
 */
@RunWith(AndroidJUnit4::class)
class StageOneTest {
    private val args = InstrumentationRegistry.getArguments()
    private val name = args.getString("nom") ?: "droit"
    private val phone = PhoneRobot(name)
    private val device = phone.device
    private fun need(what: BySelector, ms: Long = 15_000) = phone.need(what, ms)
    private fun photo(step: String) = phone.photo(step)

    @Before fun open() {
        phone.open(microphone = name != "muet")
        if (args.getString("camera") == "avant") need(By.text("Avant")).click()
        Thread.sleep(3_000) // l'image de la caméra s'installe
        if (args.getString("tourner") == "oui") {
            phone.ask("COUCHER") // temoin.py couche alors le téléphone, application ouverte
            val limit = SystemClock.uptimeMillis() + 15_000
            while (device.displayWidth < device.displayHeight && SystemClock.uptimeMillis() < limit) Thread.sleep(200)
            Thread.sleep(3_000)
        }
        photo("1-pret")
    }

    private fun film() {
        need(By.desc("Filmer")).click()
        need(By.text("Attention : rien n'est envoyé"))
    }

    @Test fun filmScreenOffThenWatch() {
        val lying = args.getString("sens") == "couche"
        assertEquals("sens de l'écran", lying, device.displayWidth > device.displayHeight)
        film()
        Thread.sleep(4_000)
        need(By.descStartsWith("Arrêter la vidéo")).click()
        need(By.textStartsWith("La vidéo continue"), 3_000)
        photo("2-appui-court")
        device.sleep()
        Thread.sleep((args.getString("eteint") ?: "6").toLong() * 1000)
        phone.wake()
        val stop = need(By.descStartsWith("Arrêter la vidéo"))
        Thread.sleep(3_000)
        assertEquals("sens gardé après l'écran de verrouillage", lying, device.displayWidth > device.displayHeight)
        photo("3-ecran-rallume")
        stop.click(1_500)
        need(By.textStartsWith("Dernière vidéo"), 30_000)
        photo("4-fin")
        need(By.text("Mes vidéos")).click()
        val play = need(By.text("Lire"))
        Thread.sleep(1_500)
        photo("5-videos")
        play.click()
        Thread.sleep(3_000)
        photo("6-lecture")
        device.pressBack()
        need(By.desc("Retour")).click()
        need(By.text("Réglages")).click()
        need(By.text("Mon ordinateur"))
        phone.reach(By.text("Lire avant de partager")).click()
        need(By.textContains("fichier de diagnostic du"))
        photo("7-diagnostic")
        device.pressBack()
        need(By.text("Mon ordinateur"))
        phone.reach(By.text("Partager le diagnostic")).click()
        assertTrue("le menu de partage s'ouvre", device.wait(Until.gone(By.text("Lire avant de partager")), 10_000))
        photo("8-partage")
        device.pressBack()
    }

    /**
     * Micro refusé : l'écran le dit avant, la prise se fait sans son, et l'écran le dit encore. À lancer avant toute
     * autorisation du micro.
     */
    @Test fun withoutMicrophone() {
        need(By.textStartsWith("Vidéo sans son : autorisez le micro"))
        need(By.desc("Filmer")).click()
        need(By.textStartsWith("Vidéo sans son : le micro"))
        Thread.sleep(5_000)
        photo("2-sans-micro")
        need(By.descStartsWith("Arrêter la vidéo")).click(1_500)
        need(By.textStartsWith("Dernière vidéo"), 30_000)
    }

    /** La fin de l'essai tue l'application en pleine prise : temoin.py vérifie que la vidéo est refaite ensuite. */
    @Test fun killedWhileFilming() {
        film()
        Thread.sleep(9_000)
    }
}
