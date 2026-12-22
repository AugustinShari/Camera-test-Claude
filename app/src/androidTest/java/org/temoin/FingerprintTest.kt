package org.temoin

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Le code d'arrêt ne se crée et ne se change qu'avec l'empreinte vérifiée par le téléphone, et lui seul arrête la prise.
 * Lancé par outils/banc/android.py après RealPhoneTest (ordinateur déjà relié) : il pose le doigt demandé par « DOIGT n ».
 */
@RunWith(AndroidJUnit4::class)
class FingerprintTest : HandsOnTest() {
    private val s = Settings(ctx)
    private val promptTitle = By.text("Confirmez votre identité")
    private fun finger(n: Int) { say("DOIGT $n"); Thread.sleep(1500) }

    /** Enregistre un doigt dans les réglages d'Android (verrouillage par code 1234 déjà posé par android.py). */
    private fun enroll(n: Int) {
        ctx.startActivity(Intent("android.settings.FINGERPRINT_ENROLL").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val end = System.nanoTime() + 90_000_000_000L
        while (System.nanoTime() < end) {
            try {
                if (sees(By.text(Pattern.compile("(?i)fingerprint added|done")), 300)) { shot("doigt-$n-ajoute"); d.findObject(By.text(Pattern.compile("(?i)done")))?.click(); d.pressHome(); return }
                val field = d.findObject(By.clazz("android.widget.EditText"))
                val go = d.findObject(By.text(Pattern.compile("(?i)more|next|i agree|agree|start|continue")))
                when {
                    field != null -> { field.text = "1234"; d.pressEnter() }
                    go != null -> go.click()
                    else -> finger(n)
                }
            } catch (e: StaleObjectException) { }
            Thread.sleep(500)
        }
        shot("doigt-$n-refuse"); throw AssertionError("impossible d'enregistrer un doigt dans les réglages d'Android")
    }

    private fun openStopPage() {
        open(); tap("Réglages"); find(By.textContains("ssistant")).click(); tap("Arrêter en sécurité"); find(By.textStartsWith("Code d'arrêt :"))
    }

    @Test fun onlyTheOwnersFingerChangesTheStopCode() {
        assumeTrue("à lancer par outils/banc/android.py", args.getString("empreinte") != null)
        enroll(1); assertEquals(BioGate.State.READY, BioGate.state(ctx))
        openStopPage()

        // Sans empreinte : rien ne s'ouvre.
        tap("Créer mon code d'arrêt"); assertTrue("Android demande l'empreinte", sees(promptTitle, 8000)); shot("empreinte-demandee")
        finger(2); assertFalse("doigt inconnu refusé", sees(By.text("Nouveau code d'arrêt"), 1500))
        d.pressBack(); assertFalse("sans empreinte, pas de code", sees(By.text("Nouveau code d'arrêt"), 1500)); assertEquals("", s.stopPin)
        say("OK sans la bonne empreinte, impossible de créer un code")

        // Avec l'empreinte.
        if (sees(promptTitle, 500)) d.pressBack()
        tap("Créer mon code d'arrêt"); assertTrue(sees(promptTitle, 8000)); finger(1)
        assertTrue("empreinte acceptée", sees(By.text("Nouveau code d'arrêt"), 8000))
        d.findObjects(By.clazz("android.widget.EditText")).let { f -> assertEquals(2, f.size); f.forEach { it.text = "4826" } }
        tap("Enregistrer"); find(By.textStartsWith("Code enregistré")); assertEquals("4826", s.stopPin); shot("code-cree")
        say("OK code d'arrêt créé avec l'empreinte")
        for (action in listOf("Changer le code", "Supprimer")) {
            tap(action); assertTrue(sees(promptTitle, 8000)); d.pressBack()
            assertFalse(sees(By.text("Nouveau code d'arrêt"), 1500)); assertEquals("$action : refusé sans empreinte", "4826", s.stopPin)
        }
        say("OK ni changement ni suppression sans l'empreinte")

        // Le code arrête la prise, un mauvais code non.
        open(); find(By.desc("Filmer")).click()
        until("l'enregistrement démarre", 20) { RecorderState.recording.value }; until("un morceau est filmé", 30) { RecorderState.segments.value > 0 }
        find(By.descStartsWith("Arrêter l'enregistrement")).longClick(); find(By.clazz("android.widget.EditText")).text = "1111"
        tap("Arrêter"); assertTrue("mauvais code refusé", sees(By.text("Code incorrect"))); assertTrue("la prise continue", RecorderState.recording.value)
        find(By.clazz("android.widget.EditText")).text = "4826"; tap("Arrêter")
        until("le bon code arrête", 10) { !RecorderState.recording.value }; until("la prise est rangée", 60) { RecorderState.finalizingSession.value == null }
        say("OK seul le code d'arrêt arrête la prise")

        // Quelqu'un ajoute SON doigt au téléphone : l'app réclame d'abord le code d'arrêt actuel.
        enroll(2); openStopPage(); tap("Changer le code")
        assertTrue("nouvelle empreinte : ancien code exigé", sees(By.text("Votre code d'arrêt d'abord"), 8000)); shot("doigt-ajoute-ancien-code")
        assertFalse(sees(promptTitle, 500)); assertEquals("4826", s.stopPin)
        say("OK une empreinte ajoutée après coup ne suffit pas"); say("FIN EMPREINTE")
    }
}
