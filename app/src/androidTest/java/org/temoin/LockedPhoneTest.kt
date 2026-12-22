package org.temoin

import android.app.KeyguardManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Téléphone verrouillé, puis faux arrêt sous la contrainte. Lancé par outils/banc/android.py après FingerprintTest :
 * verrouillage 1234 posé, code d'arrêt 4826, ordinateur relié.
 */
@RunWith(AndroidJUnit4::class)
class LockedPhoneTest : HandsOnTest() {
    private val s = Settings(ctx)
    private val locked get() = ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private val field = By.clazz("android.widget.EditText")
    private val filmButton = By.desc("Filmer"); private val stopButton = By.descStartsWith("Arrêter l'enregistrement")

    private fun lock() { d.sleep(); Thread.sleep(1500); d.wakeUp(); Thread.sleep(1000); until("le téléphone est verrouillé", 10) { locked } }
    private fun unlock() {
        d.wakeUp(); d.executeShellCommand("wm dismiss-keyguard"); Thread.sleep(1500)
        d.executeShellCommand("input text 1234"); d.executeShellCommand("input keyevent 66"); until("le téléphone est déverrouillé", 15) { !locked }
    }
    private fun code(pin: String, button: String) { find(field).text = pin; tap(button) }

    @Test fun filmsWhileLockedThenFakesTheStop() {
        assumeTrue("à lancer par outils/banc/android.py", args.getString("verrou") != null)
        assertEquals("4826", s.stopPin); s.duressPin = "9137"
        val tile = "${ctx.packageName}/.QuickRecordTile"
        d.executeShellCommand("cmd statusbar add-tile $tile"); Thread.sleep(2000)

        // Une autre app demande de filmer (ici, la ligne de commande) : l'app s'ouvre, rien ne se filme.
        d.executeShellCommand("am start -n ${ctx.packageName}/org.temoin.MainActivity -a ${MainActivity.ACTION_RECORD}"); find(filmButton); Thread.sleep(3000)
        assertFalse("une autre app ne peut pas faire filmer", RecorderState.recording.value); say("OK une autre app ne peut pas lancer une prise"); d.pressHome()

        // Écran verrouillé : un appui sur la tuile, et la prise démarre sans déverrouiller.
        lock(); d.executeShellCommand("cmd statusbar expand-settings"); Thread.sleep(2000); shot("tuile")
        // Un vrai geste : téléphone verrouillé, Android ignore les appuis simulés par commande (« click-tile »), pris pour de faux contacts.
        (d.wait(Until.findObject(By.descStartsWith("Filmer")), 3000) ?: find(By.text("Filmer"))).click()
        until("la prise démarre, téléphone verrouillé", 20) { RecorderState.recording.value }; until("un premier morceau est filmé", 30) { RecorderState.segments.value > 0 }
        assertTrue("toujours verrouillé", locked); find(stopButton); shot("filme-verrouille")
        val name = RecorderState.currentSession.value!!; say("PRISE $name")
        say("OK un appui sur la tuile filme, téléphone verrouillé")
        // Les réglages et l'historique ne s'ouvrent pas sans déverrouiller.
        d.findObject(By.text("Réglages"))?.click(); assertFalse("réglages fermés", sees(By.text("Assistant"), 1500)); assertTrue(locked)

        // Code de contrainte : l'écran dit « arrêté », la prise continue.
        find(stopButton).longClick(); code("9137", "Arrêter")
        until("faux arrêt affiché", 5) { RecorderState.decoy.value }; Thread.sleep(1500); shot("faux-arret-verrouille")
        assertTrue("la prise continue", RecorderState.recording.value); assertFalse("l'écran verrouillé est revenu", sees(stopButton, 500) || sees(filmButton, 500))
        val before = RecorderState.segments.value; until("de nouveaux morceaux arrivent pendant le faux arrêt", 20) { RecorderState.segments.value >= before + 2 }
        say("OK le code de contrainte rend l'écran verrouillé, la prise continue")

        // On oblige la personne à déverrouiller et à montrer l'app : rien ne trahit la prise.
        unlock(); open(); find(filmButton); shot("faux-arret-ouvert")
        assertFalse(sees(By.textContains("Enregistrement 0"), 500)); assertFalse(sees(By.textContains("morceaux"), 500))
        tap("Historique"); Thread.sleep(1500); shot("faux-arret-historique")
        // La prise y est, comme après un vrai arrêt : terminée. L'effacer avec le code de contrainte semble marcher, sans rien effacer.
        assertFalse("rien ne se dit en cours", sees(By.textContains("Enregistrement en cours"), 1000))
        val pieces = java.io.File(RecorderService.sessionsRoot(ctx), "$name/morceaux"); val kept = pieces.list().orEmpty().size; assertTrue(kept > 0)
        d.findObjects(By.text("Retirer du téléphone")).first().click(); find(By.text("Retirer cette prise du téléphone ?")); find(field).text = "9137"
        d.findObjects(By.text("Retirer du téléphone")).last().click(); find(By.text("Vidéos retirées de ce téléphone")); shot("faux-effacement")
        assertTrue("rien n'est effacé", pieces.list().orEmpty().size >= kept); assertTrue("restera cachée si l'app est fermée", name in ctx.getSharedPreferences("historique", 0).getString("retirees", "")!!)
        say("OK le code de contrainte fait semblant d'effacer la prise, elle continue"); d.pressBack()
        find(filmButton).longClick(); find(By.text("Vérifier votre code d'arrêt"))
        code("1111", "Valider"); assertTrue(sees(By.text("Code incorrect"))); assertTrue(RecorderState.recording.value)
        code("9137", "Valider"); Thread.sleep(1000); assertTrue("la contrainte n'arrête toujours pas", RecorderState.recording.value && RecorderState.decoy.value)
        say("OK pendant le faux arrêt, ni l'accueil ni l'historique ne trahissent la prise")

        // Seule, la personne arrête vraiment, sans devoir relancer une prise.
        find(filmButton).longClick(); code("4826", "Valider")
        until("vrai arrêt", 10) { !RecorderState.recording.value }; until("la prise est rangée", 60) { RecorderState.finalizing.value.isEmpty() }
        until("tout est envoyé", 120) { RecorderState.pending.value == 0 }
        assertFalse("plus de faux arrêt", RecorderState.decoy.value); shot("vrai-arret")
        say("OK le code d'arrêt termine la prise cachée, directement"); s.duressPin = ""; say("FIN VERROU")
    }
}
