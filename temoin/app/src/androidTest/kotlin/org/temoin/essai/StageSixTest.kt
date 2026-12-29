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
        for (digit in code) phone.reach(By.pkg(context.packageName).text("$digit")).click()
        phone.reach(By.pkg(context.packageName).text(text(R.string.code_ok))).click()
        Thread.sleep(1_500)
    }

    @Test fun onlyMyFingerCreatesTheCode() {
        val manager = context.getSystemService(BiometricManager::class.java)
        assertEquals("un doigt est enregistré", BiometricManager.BIOMETRIC_SUCCESS,
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG))
        phone.unlock()
        phone.open()
        phone.need(By.text("Réglages")).click()
        val create = By.text(text(R.string.code_create))
        phone.reach(create).click()
        val prove = By.pkg("com.android.systemui").text(text(R.string.code_prove))
        phone.need(prove)
        phone.photo("1-empreinte-demandee")
        finger(2)
        assertFalse("le doigt d'un autre", phone.sees(By.text(text(R.string.code_new))))
        phone.need(By.pkg("com.android.systemui").text(text(R.string.code_cancel))).click()
        Thread.sleep(1_500)
        assertFalse("question refusée", phone.sees(By.text(text(R.string.code_new))))
        phone.reach(create).click()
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
        phone.need(By.descStartsWith("Arrêter la vidéo")).click(1_500)
        phone.need(By.text(text(R.string.code_title)))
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

    @Test fun inTemoin() {
        phone.unlock()
        phone.open()
        phone.need(By.desc("Filmer")).click()
        hold()
        phone.photo("4-code-demande")
        wrongCode()
        phone.photo("5-mauvais-code")
        phone.need(By.text(text(R.string.code_finger))).click()
        phone.need(question)
        finger(2)
        assertTrue("le doigt d'un autre", filming)
        finger(1)
        finished("mon empreinte")
        phone.need(By.desc("Filmer")).click()
        hold()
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
        wrongCode()
        keys("4826")
        finished("le bon code, verrouillé")
        assertTrue("toujours verrouillé", phone.guard.isKeyguardLocked)
        filmLocked()
        phone.need(By.text(text(R.string.code_finger))).click()
        phone.need(question)
        phone.photo("6-empreinte-verrouille")
        finger(2)
        assertTrue("le doigt d'un autre", filming)
        finger(1)
        finished("mon empreinte, verrouillé")
    }

    private fun phonePad(code: String) {
        fun key(digit: Char) = By.pkg("com.android.systemui").text("$digit")
        for (digit in code) phone.need(key(digit)).click()
        Thread.sleep(500)
        phone.tell("chiffres-tapes")
        val enter = device.findObject(By.pkg("com.android.systemui").desc(Pattern.compile("(?i)enter|ok|confirm|done")))
        if (enter != null) enter.click() else device.executeShellCommand("input keyevent 66")
        Thread.sleep(3_000)
    }

    /** Lecteur bloqué par trop de mauvais doigts : le code du téléphone, et lui seulement, le remplace. */
    @Test fun aBlockedReaderAsksForThePhoneCode() {
        phone.unlock()
        phone.open()
        phone.need(By.desc("Filmer")).click()
        hold()
        phone.need(By.text(text(R.string.code_finger))).click()
        phone.need(question)
        // Un champ à remplir ; ou, depuis Android 17, un clavier de chiffres dans la question d'empreinte elle-même.
        val field = By.clazz("android.widget.EditText")
        val pad = By.pkg("com.android.systemui").text(Pattern.compile("(?i).*\\bPIN\\b.*"))
        repeat(8) { if (!phone.sees(field) && !phone.sees(pad)) finger(2) } // un toucher se perd parfois
        phone.tell("lecteur-bloque")
        assertTrue("bloquer le lecteur n'arrête rien", filming)
        if (phone.sees(field)) phone.type("1234") else phonePad("1234")
        phone.tell("code-tape")
        finished("le code du téléphone, lecteur bloqué")
    }
}
