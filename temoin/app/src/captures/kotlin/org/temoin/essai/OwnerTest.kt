package org.temoin.essai

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Looper
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import java.time.Duration
import java.util.concurrent.Executor

/** Une question posée par Témoin à Android, à laquelle l'essai répond. */
class Question(
    val ways: Int, val no: CharSequence?, val signal: CancellationSignal,
    val answer: BiometricPrompt.AuthenticationCallback,
)

private val questions = ArrayList<Question>()

@Implements(BiometricPrompt::class)
class SilentPrompt {
    @RealObject private lateinit var real: BiometricPrompt

    @Suppress("unused", "UNUSED_PARAMETER")
    @Implementation
    fun authenticate(signal: CancellationSignal, on: Executor, answer: BiometricPrompt.AuthenticationCallback) {
        questions += Question(real.allowedAuthenticators, real.negativeButtonText, signal, answer)
    }
}

/** D23 : pour le code d'arrêt, l'empreinte et rien d'autre. Android imité. */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [SilentPrompt::class])
class OwnerTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val finger = Authenticators.BIOMETRIC_STRONG
    private val phoneCode = Authenticators.DEVICE_CREDENTIAL

    @Before fun phone() {
        questions.clear()
        shadowOf(activity.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        Shadow.extract<ShadowBiometricManager>(activity.getSystemService(BiometricManager::class.java)).apply {
            setCanAuthenticate(true)
            setAuthenticatorType(finger)
        }
    }

    private fun later() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    private fun ask(): Deferred<Proof> {
        val proof = GlobalScope.async(Dispatchers.Main) { Owner(activity).proveByFinger("Arrêter") }
        later()
        return proof
    }

    private fun Question.refuse(times: Int) = repeat(times) { answer.onAuthenticationFailed() }.also { later() }
    private fun Question.error(code: Int) = answer.onAuthenticationError(code, "").also { later() }
    private fun Question.accept(how: Int = BiometricPrompt.AUTHENTICATION_RESULT_TYPE_BIOMETRIC) {
        val type = BiometricPrompt.AuthenticationResult::class.java
        val crypto = BiometricPrompt.CryptoObject::class.java
        answer.onAuthenticationSucceeded(
            type.getDeclaredConstructor(crypto, Int::class.java).apply { isAccessible = true }.newInstance(null, how),
        )
        later()
    }

    /** Choix de la personne : qui connaît le code du téléphone n'arrête pas la vidéo avec. */
    private fun neverThePhoneCode() = assertTrue(questions.all { it.ways == finger })

    /** « Annuler » laisserait croire que seul le doigt arrête. */
    @Test fun theWayToTheCodeIsWrittenOnTheQuestion() {
        GlobalScope.async(Dispatchers.Main) { Owner(activity).proveByFinger("Arrêter", R.string.code_type) }
        later()
        assertEquals("Taper mon code", questions.single().no)
        questions[0].error(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)
    }

    @Test fun badFingersNeverOpenAnythingElse() {
        val proof = ask()
        questions.single().refuse(20)
        neverThePhoneCode()
        assertFalse(proof.isCompleted)
        questions[0].accept()
        assertEquals(Proof.GIVEN, proof.getCompleted())
    }

    /** Un Android qui, lecteur bloqué, dirait « réussi » avec le code du téléphone. */
    @Test fun aSuccessByThePhoneCodeIsRefused() {
        val proof = ask()
        questions.single().accept(BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL)
        assertEquals(Proof.REFUSED, proof.getCompleted())
    }

    @Test fun aBlockedReaderProvesNothing() {
        for (error in 1..15) {
            questions.clear()
            val proof = ask()
            questions.single().error(error)
            assertEquals("erreur $error", 1, questions.size)
            neverThePhoneCode()
            assertEquals("erreur $error", if (error in listOf(1, 7, 9, 11, 12)) Proof.NO_FINGER else Proof.REFUSED,
                proof.getCompleted())
        }
    }

    @Test fun withoutAFingerNothingIsAsked() {
        Shadow.extract<ShadowBiometricManager>(activity.getSystemService(BiometricManager::class.java))
            .setCanAuthenticate(false)
        assertEquals(Proof.NO_FINGER, ask().getCompleted())
        assertTrue(questions.isEmpty())
    }

    /** Supprimer une vidéo, changer d'ordinateur : l'un ou l'autre, comme avant. */
    @Test fun elsewhereThePhoneCodeIsStillAllowed() {
        val proof = GlobalScope.async(Dispatchers.Main) { Owner(activity).prove("Supprimer") }
        later()
        assertEquals(finger or phoneCode, questions.single().ways)
        questions[0].accept()
        assertEquals(Proof.GIVEN, proof.getCompleted())
    }

    private fun elsewhere() =
        GlobalScope.async(Dispatchers.Main) { Owner(activity).prove("Supprimer") }.also { later() }

    /** Essai du 01/01/2027 : cinq mauvais doigts, puis neuf suppressions refusées d'un coup par « erreur 7 ». */
    @Test fun aBlockedReaderStillLeavesThePhoneCode() {
        for (locked in listOf(7, 9)) {
            questions.clear()
            val proof = elsewhere()
            questions.single().error(locked)
            assertFalse("pas de refus sans rien proposer", proof.isCompleted)
            assertEquals("le code seul", phoneCode, questions.last().ways)
            questions.last().accept(BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL)
            assertEquals(Proof.GIVEN, proof.getCompleted())
        }
    }

    /** Une seule fois : ni boucle de questions, ni passage sans preuve. */
    @Test fun aSecondRefusalIsARefusal() {
        val proof = elsewhere()
        questions.single().error(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT)
        questions.last().error(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT)
        assertEquals(2, questions.size)
        assertEquals(Proof.REFUSED, proof.getCompleted())
    }

    @Test fun givingUpIsNotAskedTwice() {
        val proof = elsewhere()
        questions.single().error(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)
        assertEquals(Proof.REFUSED, proof.getCompleted())
        assertEquals(1, questions.size)
    }
}
