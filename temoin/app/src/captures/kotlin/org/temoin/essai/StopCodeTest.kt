package org.temoin.essai

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.temoin.contrat.Journal
import org.temoin.essai.stop.Answer
import org.temoin.essai.stop.StopCode
import java.io.File

/** Le code d'arrêt (F12, S6) : un mauvais code n'arrête rien, et on ne peut pas tous les essayer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StopCodeTest {
    private val phone get() = RuntimeEnvironment.getApplication()
    private val told = ArrayList<String>()
    private var now = 1_000_000L
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) { told += "$topic | $text" }
    }

    /** Comme si Témoin venait d'être rouvert : tout est relu. */
    private fun code() = StopCode(phone, journal) { now }
    private fun boots(n: Int) = Settings.Global.putInt(phone.contentResolver, Settings.Global.BOOT_COUNT, n)

    @Before fun started() { boots(7) }

    @Test fun withoutACodeThereIsNone() {
        assertFalse(code().exists.value)
        assertEquals("rien à trouver", Answer.WRONG, code().attempt("0000"))
    }

    @Test fun onlyTheRightCodeIsGood() {
        assertTrue(code().create("4826"))
        assertTrue("gardé d'une ouverture à l'autre", code().exists.value)
        for (wrong in listOf("4827", "482", "48260", "")) assertEquals(wrong, Answer.WRONG, code().attempt(wrong))
        assertEquals(Answer.GOOD, code().attempt("4826"))
        code().create("12345678")
        assertEquals("l'ancien ne vaut plus", Answer.WRONG, code().attempt("4826"))
        assertEquals(Answer.GOOD, code().attempt("12345678"))
    }

    @Test fun aRemovedCodeIsGone() {
        code().create("4826")
        code().remove()
        assertFalse(code().exists.value)
        assertEquals(Answer.WRONG, code().attempt("4826"))
    }

    /** Le dossier des réglages remplacé par un fichier : plus rien ne s'écrit, comme sur un téléphone plein. */
    private fun full(action: () -> Unit) {
        val folder = File(phone.applicationInfo.dataDir, "shared_prefs")
        val aside = File(phone.applicationInfo.dataDir, "a-cote")
        assertTrue(folder.renameTo(aside) && folder.createNewFile())
        try { action() } finally { assertTrue(folder.delete() && aside.renameTo(folder)) }
    }

    /** Android change la mémoire avant le disque : l'écriture ratée, le nouveau code vaudrait sans qu'on le sache. */
    @Test fun aCodeThatWasNotWrittenIsNotTheCode() {
        val code = code()
        full { assertFalse(code.create("4826")) }
        assertFalse("aucun code avant, aucun après", code.exists.value)
        assertTrue(code.create("4826"))
        full { assertFalse(code.create("7391")) }
        assertEquals("l'ancien vaut toujours", Answer.GOOD, code.attempt("4826"))
        assertEquals(Answer.WRONG, code.attempt("7391"))
    }

    @Test fun aCodeThatCouldNotBeRemovedIsStillThere() {
        val code = code()
        code.create("4826")
        full { assertFalse(code.remove()) }
        assertTrue(code.exists.value)
        assertEquals(Answer.GOOD, code.attempt("4826"))
    }

    /** Compteur de démarrages absent : l'heure gardée peut être celle d'avant, des jours plus loin. */
    @Test fun aWaitNeverLastsDays() {
        now = 900_000_000
        code().create("4826")
        repeat(5) { code().attempt("0000") }
        now = 40_000
        assertEquals(0, code().waitSeconds())
    }

    /** Cinq essais libres, puis une attente qui grandit ; fermer Témoin ne la raccourcit pas. */
    @Test fun codesCannotAllBeTried() {
        code().create("4826")
        repeat(4) { assertEquals(Answer.WRONG, code().attempt("000$it")) }
        assertEquals(0, code().waitSeconds())
        assertEquals(Answer.WRONG, code().attempt("0004"))
        for (seconds in listOf(30, 60, 120, 240, 300, 300)) {
            assertEquals(seconds, code().waitSeconds())
            assertEquals("même le bon doit attendre", Answer.WAIT, code().attempt("4826"))
            now += seconds * 1000L - 1
            assertEquals("pas encore", Answer.WAIT, code().attempt("4826"))
            now += 1
            assertEquals(Answer.WRONG, code().attempt("9999"))
        }
        now += 300_000
        assertEquals(Answer.GOOD, code().attempt("4826"))
        assertEquals("compte remis à zéro", 0, code().waitSeconds())
        assertEquals(Answer.WRONG, code().attempt("0000"))
        assertEquals(0, code().waitSeconds())
    }

    /** L'heure du téléphone se change à la main : l'attente se compte depuis son démarrage, et repart de là. */
    @Test fun restartingThePhoneDoesNotSkipTheWait() {
        code().create("4826")
        repeat(5) { code().attempt("0000") }
        boots(8)
        now = 10_000
        assertEquals(20, code().waitSeconds())
        now = 30_000
        assertEquals(0, code().waitSeconds())
    }

    @Test fun theOwnerStartsAgainFromZero() {
        code().create("4826")
        repeat(5) { code().attempt("0000") }
        code().forgive()
        assertEquals(0, code().waitSeconds())
    }

    /** Un nouveau code n'hérite pas de l'attente de l'ancien : l'empreinte vient d'être donnée. */
    @Test fun aNewCodeStartsFromZero() {
        code().create("4826")
        repeat(5) { code().attempt("0000") }
        code().create("7391")
        assertEquals(Answer.GOOD, code().attempt("7391"))
    }

    /** Beaucoup prennent le même code partout : ni le fichier ni le diagnostic ne doivent le dire. */
    @Test fun theCodeIsWrittenNowhere() {
        code().create("48265173")
        code().attempt("48265173")
        code().attempt("90817263")
        val saved = phone.getSharedPreferences("code-d-arret", 0).all.toString()
        for (secret in listOf("48265173", "90817263")) {
            assertFalse(saved, secret in saved)
            assertFalse("$told", told.any { secret in it })
        }
    }
}
