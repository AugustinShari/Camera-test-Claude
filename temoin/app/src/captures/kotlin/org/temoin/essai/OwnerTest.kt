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
class Question(val ways: Int, val signal: CancellationSignal, val answer: BiometricPrompt.AuthenticationCallback)

private val questions = ArrayList<Question>()

@Implements(BiometricPrompt::class)
class SilentPrompt {
    @RealObject private lateinit var real: BiometricPrompt

    @Suppress("unused", "UNUSED_PARAMETER")
    @Implementation
    fun authenticate(signal: CancellationSignal, on: Executor, answer: BiometricPrompt.AuthenticationCallback) {
        questions += Question(real.allowedAuthenticators, signal, answer)
    }
}

/** D23 : l'empreinte, et le code du téléphone seulement quand elle ne peut pas servir. Android imité. */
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
    private fun Question.accept() {
        answer.onAuthenticationSucceeded(Shadow.newInstanceOf(BiometricPrompt.AuthenticationResult::class.java))
        later()
    }

    /** Vu le 29/12/2026 : Android 17 garde la question, prend le code du téléphone, puis redemande le doigt. */
    @Test fun android17NeverSaysTheReaderIsBlocked() {
        val proof = ask()
        questions.single().refuse(4)
        assertTrue("la question d'empreinte est retirée", questions[0].signal.isCanceled)
        assertEquals("le code du téléphone est demandé", listOf(finger, phoneCode), questions.map { it.ways })
        questions[0].error(BiometricPrompt.BIOMETRIC_ERROR_CANCELED) // écho de notre propre retrait
        assertFalse(proof.isCompleted)
        questions[1].accept()
        assertEquals(Proof.GIVEN, proof.getCompleted())
    }

    @Test fun olderAndroidSaysIt() {
        val proof = ask()
        questions.single().error(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT)
        assertEquals(listOf(finger, phoneCode), questions.map { it.ways })
        questions[1].error(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)
        assertEquals(Proof.REFUSED, proof.getCompleted())
    }

    @Test fun aFewBadFingersAreNotEnough() {
        val proof = ask()
        questions.single().refuse(3)
        assertFalse(questions[0].signal.isCanceled)
        questions[0].accept()
        assertEquals(Proof.GIVEN, proof.getCompleted())
        val second = ask()
        questions[1].refuse(3)
        questions[1].error(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)
        assertEquals(Proof.REFUSED, second.getCompleted())
        assertEquals("jamais le code du téléphone", listOf(finger, finger), questions.map { it.ways })
    }
}
