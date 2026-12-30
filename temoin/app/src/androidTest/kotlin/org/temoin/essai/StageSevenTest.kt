package org.temoin.essai

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.temoin.PairingCode
import java.util.regex.Pattern

/**
 * Étape 7 : le premier lancement, comme un proche à qui l'on donne le téléphone. Témoin vient d'être installé : aucune
 * autorisation n'est donnée d'avance. outils/banc/temoin.py et envoi.py le lancent en premier, puis effacent tout.
 */
@RunWith(AndroidJUnit4::class)
class StageSevenTest {
    private val args = InstrumentationRegistry.getArguments()
    private val phone = PhoneRobot(args.getString("nom") ?: "premier")

    private fun page(n: Int, ms: Long = 15_000) = phone.need(By.text("Page $n sur 4"), ms)

    /** Les vraies questions d'Android : « la première réponse », comme la page le demande. */
    private fun allow() {
        phone.launch()
        page(1)
        phone.photo("1-autoriser")
        phone.tap(By.text("Continuer"))
        val yes = By.res(Pattern.compile(".*:id/permission_allow_(foreground_only_)?button"))
        val limit = System.currentTimeMillis() + 40_000
        while (!phone.sees(By.text("Page 2 sur 4")) && System.currentTimeMillis() < limit) {
            if (phone.sees(yes)) phone.tap(yes)
            Thread.sleep(700)
        }
        page(2)
    }

    @Test fun withoutComputer() {
        allow()
        phone.photo("2-relier")
        phone.tap(By.text("Plus tard"))
        page(4)
        phone.device.pressBack()
        page(2)
        phone.tap(By.text("Plus tard"))
        page(4)
        phone.photo("4-bouton")
        phone.tap(By.text(if (Build.VERSION.SDK_INT >= 33) "Plus tard" else "Commencer"))
        phone.need(phone.filmButton)
        phone.launch()
        phone.need(phone.filmButton)
        assertFalse("une seule fois", phone.sees(By.textStartsWith("Page ")))
        phone.tap(By.text("Réglages"))
        phone.tap(By.text("Ouvrir l'aide"), scroll = true)
        phone.need(By.text("Ma vidéo est-elle à l'abri ?"))
        phone.photo("5-aide")
        phone.tap(By.text("Revoir les quatre pages"), scroll = true)
        page(1)
    }

    /** Une caméra virtuelle ne voit pas le carré : le lecteur s'ouvre, puis le code est donné. */
    @Test fun withTheComputer() {
        allow()
        phone.tap(By.text("Scanner"))
        phone.need(By.textStartsWith("Ouvrez Témoin sur l'ordinateur"))
        Thread.sleep(3_000)
        phone.device.pressBack()
        page(2)
        phone.app.sending.link(checkNotNull(PairingCode.parse(checkNotNull(args.getString("code")))))
        phone.need(By.text("Ordinateur relié"), 30_000)
        phone.photo("2-relie")
        phone.tap(By.text("Continuer"))
        page(3)
        phone.photo("3-essai")
        phone.tap(By.text("Filmer 5 secondes"))
        phone.need(By.descStartsWith("Arrêter la vidéo"), 30_000)
        phone.photo("3-filme")
        phone.need(By.text("Bien arrivée"), 90_000) // personne n'a rien touché : elle s'est arrêtée seule
        phone.photo("3-arrivee")
        phone.tap(By.text("Continuer"))
        page(4)
        if (Build.VERSION.SDK_INT >= 33) {
            phone.tap(By.text("Ajouter le bouton"))
            phone.tap(By.pkg("com.android.systemui").text(Pattern.compile("(?i)add tile|ajouter.*")))
            phone.need(By.text("« Filmer » est dans le volet".replace("« ", "«\u00A0").replace(" »", "\u00A0»")))
            phone.photo("4-ajoute")
        }
        phone.tap(By.text("Commencer"))
        phone.need(phone.filmButton)
        phone.tap(By.text("Mes vidéos"))
        phone.need(By.textStartsWith("Aujourd'hui"))
        phone.need(By.text("À l'abri sur mon ordinateur"))
        phone.photo("5-videos")
        phone.tap(By.text("Lire"))
        Thread.sleep(3_000)
        phone.photo("6-lecture")
    }
}
