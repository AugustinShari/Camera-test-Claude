package org.temoin.essai

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

enum class Proof { GIVEN, REFUSED, NO_LOCK }

/** Demande à Android si c'est bien la personne : empreinte, ou code du téléphone. Témoin ne voit ni l'un ni l'autre. */
class Owner(private val activity: Activity) {
    private val ways = Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL

    suspend fun prove(title: String): Proof {
        // Seulement s'il n'y a vraiment ni code ni empreinte. Lecteur bloqué après cinq mauvais doigts, protection
        // contre le vol : Android dit aussi « impossible », et n'importe qui passerait. On demande, et il refusera.
        if (!activity.getSystemService(KeyguardManager::class.java).isDeviceSecure) return Proof.NO_LOCK
        return suspendCancellableCoroutine { waiting ->
            val signal = CancellationSignal()
            waiting.invokeOnCancellation { signal.cancel() }
            val answer = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = end(Proof.GIVEN)
                override fun onAuthenticationError(code: Int, message: CharSequence) = end(Proof.REFUSED)
                private fun end(proof: Proof) { if (waiting.isActive) waiting.resume(proof) }
            }
            BiometricPrompt.Builder(activity).setTitle(title).setAllowedAuthenticators(ways).build()
                .authenticate(signal, activity.mainExecutor, answer)
        }
    }
}
