package org.temoin.essai

import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.temoin.essai.take.TakeState
import java.io.File
import java.util.regex.Pattern

/**
 * Étape 6 comme la ferait une personne : créer le code d'arrêt, se tromper, l'oublier, arrêter. Le banc pose sur le
 * lecteur virtuel le doigt demandé par « DOIGT n » : 1 est celui de la personne, 2 celui d'un autre.
 */
@RunWith(AndroidJUnit4::class)
class StageSixTest {
    private val phone = PhoneRobot(InstrumentationRegistry.getArguments().getString("nom") ?: "code")
    private val device = phone.device
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val question = By.pkg("com.android.systemui").text(text(R.string.code_stop_prove))

    private fun text(id: Int) = context.getString(id)
    private fun finger(n: Int) {
        phone.ask("DOIGT $n")
        Thread.sleep(2_500)
    }

    private fun any(words: String) = By.text(Pattern.compile("(?i)($words)"))

    /** Dans les réglages d'Android, comme une personne. */
    @Test fun enrollMyFinger() {
        phone.unlock()
        val settings = Intent("android.settings.FINGERPRINT_ENROLL")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(settings)
        val end = SystemClock.elapsedRealtime() + 120_000
        while (SystemClock.elapsedRealtime() < end) {
            Thread.sleep(700)
            try {
                val field = device.findObject(By.clazz("android.widget.EditText"))
                val go = device.findObject(any("more|next|i agree|agree|start|continue"))
                val done = device.findObject(any("done"))
                when {
                    done != null -> return done.click()
                    field != null -> phone.type("1234")
                    go != null -> go.click()
                    else -> finger(1)
                }
            } catch (e: StaleObjectException) { // l'écran vient de changer : le relire
                continue
            }
        }
        phone.photo("doigt-refuse")
        throw AssertionError("Android n'a pas enregistré le doigt")
    }

    private fun keys(code: String) {
        for (digit in code) phone.tap(By.pkg(context.packageName).text("$digit"), scroll = true)
        phone.tap(By.pkg(context.packageName).text(text(R.string.code_ok)), scroll = true)
        Thread.sleep(1_500)
    }

    @Test fun onlyMyFingerCreatesTheCode() {
        val manager = context.getSystemService(BiometricManager::class.java)
        assertEquals("un doigt est enregistré", BiometricManager.BIOMETRIC_SUCCESS,
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG))
        phone.unlock()
        phone.open()
        phone.tap(By.text("Réglages"))
        val create = By.text(text(R.string.code_create))
        phone.tap(create, scroll = true)
        val prove = By.pkg("com.android.systemui").text(text(R.string.code_prove))
        phone.need(prove)
        phone.photo("1-empreinte-demandee")
        finger(2)
        assertFalse("le doigt d'un autre", phone.sees(By.text(text(R.string.code_new))))
        phone.tap(By.pkg("com.android.systemui").text(text(R.string.code_cancel)))
        Thread.sleep(1_500)
        assertFalse("question refusée", phone.sees(By.text(text(R.string.code_new))))
        phone.tap(create, scroll = true)
        phone.need(prove)
        finger(1)
        phone.need(By.text(text(R.string.code_new)))
        phone.photo("2-nouveau-code")
        keys("4826")
        phone.need(By.text(text(R.string.code_again)))
        keys("4826")
        phone.reach(By.text(text(R.string.code_there)))
        phone.photo("3-code-cree")
        assertTrue(phone.app.stopCode.exists.value)
    }

    private val filming get() = phone.app.takes.state.value is TakeState.Recording

    private fun hold() {
        phone.tap(By.descStartsWith("Arrêter la vidéo"), 1_500)
        phone.need(question) // l'empreinte d'abord, sans rien toucher de plus
    }

    /** « Taper mon code », sur la question d'Android : le clavier de Témoin était dessous. */
    private fun toTheCode() {
        phone.tap(By.pkg("com.android.systemui").text(text(R.string.code_type)))
        phone.need(By.text(text(R.string.code_title)))
        Thread.sleep(1_000)
    }

    private fun finished(how: String) {
        val end = SystemClock.elapsedRealtime() + 10_000
        while (filming && SystemClock.elapsedRealtime() < end) Thread.sleep(100)
        if (filming) phone.photo("pas-arretee")
        assertFalse("arrêtée : $how", filming)
        phone.need(By.textStartsWith("Dernière vidéo"), 30_000)
    }

    private fun wrongCode() {
        keys("1111")
        phone.need(By.text(text(R.string.code_wrong)))
        assertTrue("un mauvais code n'arrête rien", filming)
    }

    /** Témoin à peine ouvert, un seul toucher suffit. Le banc le rouvre à chaque fois. */
    @Test fun filmsAsSoonAsItOpens() {
        phone.unlock()
        phone.open()
        phone.tap(phone.filmButton)
        val end = SystemClock.elapsedRealtime() + 10_000
        while (!filming && SystemClock.elapsedRealtime() < end) Thread.sleep(50)
        assertTrue("le toucher a compté : ${phone.app.takes.state.value}", filming)
        phone.tap(By.descStartsWith("Arrêter la vidéo"), 1_500)
        finished("appui long")
    }

    @Test fun inTemoin() {
        phone.unlock()
        phone.open()
        phone.tap(phone.filmButton)
        hold()
        phone.photo("4-empreinte-d-abord")
        toTheCode()
        wrongCode()
        phone.photo("5-mauvais-code")
        phone.tap(By.text(text(R.string.code_finger)))
        phone.need(question)
        finger(2)
        assertTrue("le doigt d'un autre", filming)
        finger(1)
        finished("mon empreinte")
        phone.tap(phone.filmButton)
        hold()
        finger(1)
        finished("un appui long et mon empreinte, rien d'autre")
        phone.tap(phone.filmButton)
        hold()
        toTheCode()
        keys("4826")
        finished("le bon code")
    }

    private fun filmLocked() {
        phone.lock()
        phone.tile().click()
        Thread.sleep(3_000)
        hold()
        assertTrue("toujours verrouillé", phone.guard.isKeyguardLocked)
    }

    /** Par-dessus l'écran verrouillé : Android y lit aussi le doigt pour déverrouiller. */
    @Test fun lockedWithTheCodeThenMyFinger() {
        phone.unlock()
        phone.open()
        filmLocked()
        toTheCode()
        wrongCode()
        keys("4826")
        finished("le bon code, verrouillé")
        assertTrue("toujours verrouillé", phone.guard.isKeyguardLocked)
        filmLocked()
        phone.photo("6-empreinte-verrouille")
        finger(2)
        assertTrue("le doigt d'un autre", filming)
        finger(1)
        finished("mon empreinte, verrouillé")
    }

    /** D25 : un code d'arrêt existe, c'est lui qui remplace l'empreinte pour supprimer, jamais celui du téléphone. */
    @Test fun myCodeDeletesToo() {
        val prises = File(phone.app.filesDir, "prises")
        fun left() = prises.list().orEmpty().size
        val asked = By.pkg("com.android.systemui").text(text(R.string.delete_prove))
        fun delete() {
            phone.reach(By.text(text(R.string.delete))).click()
            phone.need(By.text(text(R.string.delete_yes))).click()
            phone.need(asked)
        }
        phone.unlock()
        phone.open()
        val before = left()
        assertTrue("au moins deux vidéos", before >= 2)
        phone.need(By.text(text(R.string.videos))).click()
        delete()
        finger(2)
        assertEquals("le doigt d'un autre", before, left())
        phone.tap(By.pkg("com.android.systemui").text(text(R.string.code_type)))
        phone.need(By.text(text(R.string.delete_code_title)))
        phone.photo("7-code-pour-supprimer")
        keys("1234")
        phone.need(By.text(text(R.string.code_wrong)))
        assertEquals("le code du téléphone n'est pas le bon", before, left())
        keys("4826")
        phone.need(By.text(text(R.string.videos)))
        assertEquals("le code d'arrêt", before - 1, left())
        delete()
        finger(1)
        phone.need(By.text(text(R.string.videos)))
        assertEquals("mon empreinte", before - 2, left())
    }

    private fun phonePad(code: String) {
        fun key(digit: Char) = By.pkg("com.android.systemui").text("$digit")
        for (digit in code) phone.tap(key(digit))
        Thread.sleep(500)
        phone.tell("chiffres-tapes")
        val enter = device.findObject(By.pkg("com.android.systemui").desc(Pattern.compile("(?i)enter|ok|confirm|done")))
        if (enter != null) enter.click() else device.executeShellCommand("input keyevent 66")
        Thread.sleep(3_000)
    }

    /**
     * Qui connaît le code du téléphone n'arrête pas la vidéo avec, même après avoir bloqué le lecteur. Android 11 rend
     * la main ; Android 17 prend lui-même ce code pour débloquer le lecteur, puis redemande le doigt.
     */
    @Test fun thePhoneCodeNeverStops() {
        phone.unlock()
        phone.open()
        phone.tap(phone.filmButton)
        hold()
        repeat(8) { if (phone.sees(question)) finger(2) } // un toucher se perd parfois
        phone.tell("lecteur-bloque")
        assertFalse("le lecteur est bloqué", phone.sees(question))
        assertTrue("bloquer le lecteur n'arrête rien", filming)
        if (phone.sees(By.pkg("com.android.systemui").text(Pattern.compile("(?i).*\\bPIN\\b.*")))) {
            phonePad("1234")
            phone.tell("code-tape")
            assertTrue("le code du téléphone n'arrête rien", filming)
            toTheCode()
        }
        assertFalse("aucun autre passage", phone.sees(By.clazz("android.widget.EditText")))
        keys("4826")
        finished("le code d'arrêt, lecteur bloqué")
    }
}
