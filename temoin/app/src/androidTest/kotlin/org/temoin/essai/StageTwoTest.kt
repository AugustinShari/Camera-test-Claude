package org.temoin.essai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.temoin.PairingCode
import java.io.File
import java.util.regex.Pattern

/**
 * Étape 2 comme la ferait une personne : relier l'ordinateur, filmer, voir la vidéo mise à l'abri pendant la prise. Le
 * vrai logiciel d'ordinateur tourne à côté ; outils/banc/envoi.py le lance, coupe le réseau à la demande, puis compare.
 */
@RunWith(AndroidJUnit4::class)
class StageTwoTest {
    private val args = InstrumentationRegistry.getArguments()
    private val phone = PhoneRobot(args.getString("nom") ?: "envoi")
    private val safe = By.text(Pattern.compile("\\d.* déjà à l'abri")) // pas « Envoi en retard : … »
    private val notSafe = By.text(Pattern.compile("Pas (encore )?à l'abri.*"))

    @Before fun open() = phone.open()

    private fun film() {
        phone.need(phone.filmButton).click()
        phone.need(safe, 30_000)
    }

    /** Pas de carré à viser devant une caméra virtuelle : l'écran du lecteur s'ouvre, puis le code est donné. */
    @Test fun link() {
        phone.need(By.text("Aucun ordinateur relié : reliez-le dans Réglages"))
        phone.need(By.text("Réglages")).click()
        phone.need(By.text("Aucun ordinateur relié"))
        phone.photo("1-sans-ordinateur")
        phone.need(By.text("Relier mon ordinateur")).click()
        phone.need(By.textStartsWith("Ouvrez Témoin sur l'ordinateur"))
        Thread.sleep(4_000)
        phone.photo("2-lecteur")
        phone.device.pressBack()
        phone.app.sending.link(checkNotNull(PairingCode.parse(checkNotNull(args.getString("code")))))
        phone.need(By.text("Relié et joignable"))
        phone.need(By.text("Vérifier")).click()
        phone.need(By.text("Relié et joignable"))
        phone.photo("3-relie")
        phone.need(By.desc("Retour")).click()
        phone.need(phone.filmButton)
        Thread.sleep(2_000)
        phone.photo("4-pret")
    }

    @Test fun filmThroughCuts() {
        film()
        Thread.sleep(5_000)
        phone.photo("5-a-l-abri")
        phone.device.sleep()
        Thread.sleep((args.getString("eteint") ?: "8").toLong() * 1000)
        phone.wake()
        phone.need(safe)
        phone.photo("6-ecran-rallume")
        phone.ask("COUPER")
        phone.need(By.textStartsWith("L'ordinateur ne répond pas"), 40_000)
        phone.photo("7-ordinateur-muet")
        phone.ask("RETABLIR")
        phone.need(safe, 40_000)
        phone.ask("AVION")
        phone.need(By.textStartsWith("Pas de réseau"), 40_000)
        phone.photo("8-sans-reseau")
        phone.ask("RETOUR")
        phone.need(safe, 60_000)
        phone.need(By.descStartsWith("Arrêter la vidéo")).click(1_500)
        phone.need(By.text("Dernière vidéo : à l'abri"), 60_000)
        phone.photo("9-fin")
        phone.need(By.text("Mes vidéos")).click()
        phone.need(By.text("À l'abri sur mon ordinateur"))
        phone.photo("10-videos")
    }

    /** La fin de l'essai tue l'application en pleine prise. */
    @Test fun killedWhileFilming() {
        film()
        Thread.sleep(8_000)
    }

    /** L'ordinateur n'a plus la dernière vidéo : le téléphone le dit à l'ouverture, puis la renvoie. */
    @Test fun sendAgainWhatTheComputerLost() {
        phone.ask("AVERTI") // avant « Mes vidéos », qui efface la notification : elle a été vue
        Thread.sleep(12_000)
        phone.need(By.text("Mes vidéos")).click()
        val again = phone.need(By.text("Renvoyer sur mon ordinateur"), 30_000)
        phone.photo("15-renvoyer")
        Thread.sleep(1_000)
        phone.ask("VU")
        Thread.sleep(2_000)
        again.click()
        val limit = System.currentTimeMillis() + 60_000
        while (phone.sees(notSafe) && System.currentTimeMillis() < limit)
            Thread.sleep(300)
        phone.photo("16-renvoyee")
        phone.need(By.text("À l'abri sur mon ordinateur"))
        assertTrue("plus rien à renvoyer", !phone.sees(notSafe))
    }

    /** Supprimer : rien ne part sans le code du téléphone, puis une vidéo, puis toutes. Code posé : 1234. */
    @Test fun deleteOnlyWithTheCode() {
        val prises = File(phone.app.filesDir, "prises")
        fun left() = prises.list().orEmpty().size
        fun code(text: String?) {
            phone.need(By.text("Confirmez la suppression"))
            Thread.sleep(1_500)
            phone.photo("13-code")
            if (text == null) return repeat(2) {
                if (phone.sees(By.text("Confirmez la suppression"))) phone.device.pressBack()
            }
            phone.device.executeShellCommand("input text $text")
            phone.device.executeShellCommand("input keyevent 66")
        }
        val before = left()
        assertTrue("au moins deux vidéos", before >= 2)
        phone.need(By.text("Mes vidéos")).click()
        phone.reach(By.text("Supprimer du téléphone")).click()
        phone.need(By.textStartsWith("Une copie est arrivée"))
        phone.photo("12-supprimer")
        phone.need(By.text("Supprimer")).click()
        code(null)
        Thread.sleep(2_000)
        assertEquals("refusé : tout est encore là", before, left())
        phone.need(By.text("Supprimer")).click()
        code("1234")
        phone.need(By.text("Mes vidéos"))
        assertEquals(before - 1, left())
        phone.reach(By.text("Tout supprimer")).click()
        phone.need(By.text("Tout supprimer du téléphone ?"))
        phone.photo("14-tout")
        phone.need(By.text("Supprimer")).click()
        code("1234")
        phone.need(By.text("Aucune vidéo pour l'instant."))
        assertEquals(0, left())
    }

    /** Étape 3 : plus de réseau en pleine prise, puis le banc d'essai redémarre le téléphone. */
    @Test fun offlineUntilRestart() {
        film()
        phone.ask("AVION")
        phone.need(By.textStartsWith("Pas de réseau"), 40_000)
        Thread.sleep(8_000)
        phone.need(By.descStartsWith("Arrêter la vidéo")).click(1_500)
        phone.need(By.text("Dernière vidéo : pas encore à l'abri, l'envoi reprendra"), 30_000)
        phone.photo("11-hors-reseau")
        phone.ask("REDEMARRER") // avant la fin de l'essai, qui forcerait l'arrêt de Témoin et annulerait tout
        Thread.sleep(120_000)
    }

    /** Réglages, « Dehors, en 4G ou 5G » : fait ces choix à l'écran, puis revient filmer. */
    @Test fun choose() {
        phone.need(By.text("Réglages")).click()
        phone.reach(By.text("Choisir ce qui part")).click()
        for (option in checkNotNull(args.getString("choix")).split(";")) {
            phone.reach(By.text(option)).click()
            Thread.sleep(500)
        }
        phone.photo("22-choix")
        phone.need(By.desc("Retour")).click()
        phone.need(By.text("Mon ordinateur"))
        phone.need(By.desc("Retour")).click()
        phone.need(phone.filmButton)
    }

    /** Décision D17 : tout arrive dehors, sans jamais retrouver de Wi-Fi. */
    @Test fun everythingArrivesOutside() {
        choose()
        film()
        Thread.sleep(8_000)
        phone.ask("PENDANT LA PRISE")
        Thread.sleep(4_000)
        phone.need(By.descStartsWith("Arrêter la vidéo")).click(1_500)
        phone.need(By.text("Dernière vidéo : à l'abri"), 120_000)
        phone.photo("23-tout-dehors")
        phone.need(By.text("Mes vidéos")).click()
        phone.need(By.text("À l'abri sur mon ordinateur"))
    }

    /** Étape 4 : plus de Wi-Fi. La copie légère arrive pendant la prise, et la haute qualité attend. */
    private fun filmInTheStreet() {
        film()
        Thread.sleep((args.getString("duree") ?: "8").toLong() * 1000)
        phone.need(safe)
        phone.photo("17-dans-la-rue")
        phone.ask("PENDANT LA PRISE")
        Thread.sleep(4_000)
        phone.need(By.descStartsWith("Arrêter la vidéo")).click(1_500)
        phone.need(By.textStartsWith("Dernière vidéo : à l'abri en copie légère"), 60_000)
        phone.photo("18-copie-legere")
    }

    @Test fun lightCopyThenWifiComesBack() {
        filmInTheStreet()
        phone.need(By.text("Mes vidéos")).click()
        phone.need(By.text("À l'abri en copie légère, la suite en Wi-Fi"))
        phone.photo("19-en-attente-du-wifi")
        phone.ask("COPIE LEGERE")
        Thread.sleep(12_000)
        assertTrue("toujours en attente", phone.sees(By.text("À l'abri en copie légère, la suite en Wi-Fi")))
        phone.ask("WIFI")
        val limit = System.currentTimeMillis() + 90_000
        while (phone.sees(By.textStartsWith("À l'abri en copie")) && System.currentTimeMillis() < limit)
            Thread.sleep(300)
        assertTrue("la haute qualité est partie", !phone.sees(By.textStartsWith("À l'abri en copie")))
        phone.need(By.text("À l'abri sur mon ordinateur"))
        phone.photo("20-tout-est-arrive")
        phone.need(By.desc("Retour")).click()
        phone.need(By.text("Réglages")).click()
        phone.need(By.text("Installer Tailscale"))
        phone.photo("21-dehors")
    }

    @Test fun lightCopyThenRestart() {
        filmInTheStreet()
        phone.ask("REDEMARRER")
        Thread.sleep(120_000)
    }

    /** Filme jusqu'à ce que le banc d'essai éteigne le téléphone d'un coup. */
    @Test fun filmUntilPowerIsCut() {
        film()
        phone.need(By.text("00:10"), 30_000)
        phone.ask("DIX SECONDES")
        Thread.sleep(300_000)
    }
}
