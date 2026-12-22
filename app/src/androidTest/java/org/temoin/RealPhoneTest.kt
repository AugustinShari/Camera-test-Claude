package org.temoin

import android.content.Intent
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

/** Gestes d'une personne sur un vrai Android : chercher un texte à l'écran, le toucher, attendre. */
abstract class HandsOnTest {
    protected val inst = InstrumentationRegistry.getInstrumentation()
    protected val ctx = inst.targetContext
    protected val args = InstrumentationRegistry.getArguments()
    protected val d = UiDevice.getInstance(inst)
    private var shots = 0

    protected fun say(m: String) { Log.i("TemoinEssai", m) }
    protected fun shot(name: String) { d.takeScreenshot(File(ctx.getExternalFilesDir(null), "${javaClass.simpleName.take(4)}-${++shots}-$name.png")) }
    protected fun open() {
        // Android ignore parfois un lancement demandé juste après un retour à l'accueil : recommencer jusqu'à voir l'app.
        for (i in 1..4) {
            ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            if (d.wait(androidx.test.uiautomator.Until.hasObject(By.pkg(ctx.packageName).depth(0)), 5_000) == true) return
        }
    }
    protected fun sees(what: BySelector, ms: Long = 2500) = d.wait(Until.hasObject(what), ms) == true

    /** Cherche un élément, en faisant défiler la page comme le ferait une personne. */
    protected fun find(what: BySelector, seconds: Int = 20): UiObject2 {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (true) {
            d.wait(Until.findObject(what), 1500)?.let { return it }
            if (System.nanoTime() > end) { shot("introuvable"); throw AssertionError("introuvable à l'écran : $what") }
            d.swipe(d.displayWidth / 2, d.displayHeight * 11 / 20, d.displayWidth / 2, d.displayHeight / 5, 20) // au-dessus du clavier : y glisser le doigt taperait des mots
        }
    }
    protected fun tap(text: String) {
        repeat(3) { try { find(By.text(text)).click(); say("touché : $text"); return } catch (e: StaleObjectException) { Thread.sleep(300) } } // la page a bougé entre-temps
        throw AssertionError("« $text » change sans arrêt")
    }
    protected fun until(what: String, seconds: Int, ok: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!ok()) {
            if (System.nanoTime() > end) { shot("trop-long"); throw AssertionError("$what : toujours pas après $seconds s (erreur : ${RecorderState.error.value} ; envoi : ${RecorderState.uploadError.value} ; en attente : ${RecorderState.pending.value})") }
            Thread.sleep(200)
        }
    }
}

/**
 * Sur un vrai Android, les gestes d'une personne qui ouvre Témoin pour la première fois, relie son ordinateur et filme.
 * Lancé par outils/banc/android.py, qui joue l'ordinateur, coupe le réseau pendant la prise, puis contrôle la vidéo reçue.
 */
@RunWith(AndroidJUnit4::class)
class RealPhoneTest : HandsOnTest() {
    @Test fun pairFilmStop() {
        val code = args.getString("code"); assumeTrue("à lancer par outils/banc/android.py", code != null)
        val seconds = (args.getString("duree") ?: "20").toInt()
        d.wakeUp()
        open()

        // Premier lancement : profil, puis assistant.
        find(By.text("Comment allez-vous utiliser Témoin ?")); shot("profil")
        tap("Continuer avec le profil Simple")
        tap("Mon ordinateur")
        tap("Pas de caméra ? Coller le code")
        find(By.clazz("android.widget.EditText")).text = code
        tap("Relier"); find(By.text(PairingCode.parse(code!!)!!.control)); shot("numero-de-controle"); tap("Oui, c'est le même")
        find(By.textStartsWith("Ordinateur relié")); shot("ordinateur-relie")
        d.pressBack(); find(By.text("Assistant")); d.pressBack()

        // Filmer : un appui, puis les autorisations d'Android.
        find(By.desc("Filmer")); shot("accueil")
        assertEquals("aucun message d'erreur une fois l'ordinateur relié", false, sees(By.textContains("Aucun stockage"), 500))
        find(By.desc("Filmer")).click()
        val allow = By.res(Pattern.compile(".*:id/permission_allow(_foreground_only)?_button"))
        repeat(4) { if (!RecorderState.recording.value) { d.wait(Until.findObject(allow), 4000)?.click(); Thread.sleep(700) } }
        until("l'enregistrement démarre", 20) { RecorderState.recording.value }
        until("un premier morceau est filmé", 30) { RecorderState.segments.value > 0 }
        val name = RecorderState.currentSession.value!!
        say("DEBUT $name ${RecorderState.codec.value} légère=${RecorderState.lightActive.value}")
        val end = System.nanoTime() + seconds * 1_000_000_000L
        var seen: String? = null
        Thread.sleep(3000); shot("enregistrement")
        while (System.nanoTime() < end) {
            val m = listOfNotNull(RecorderState.error.value, RecorderState.uploadError.value).joinToString(" | ")
            if (m != seen) { say("message : ${m.ifEmpty { "aucun" }}"); seen = m }
            Thread.sleep(250)
        }

        // Arrêter : appui long, puis tout doit partir.
        find(By.descStartsWith("Arrêter l'enregistrement")).longClick()
        until("l'enregistrement s'arrête", 10) { !RecorderState.recording.value }
        say("ARRET ${RecorderState.segments.value} morceaux")
        until("la vidéo complète est prête", 90) { RecorderState.finalizing.value.isEmpty() }
        until("tout est envoyé", 240) { RecorderState.pending.value == 0 }
        say("ENVOYE ${RecorderState.uploaded.value} fichiers"); shot("tout-envoye")
        tap("Historique")
        find(By.textContains("à l'abri")); shot("historique")
        assertEquals("aucune erreur affichée à la fin", null, RecorderState.error.value)
        say("FIN")
    }
}
