package org.temoin.essai

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.temoin.essai.stop.fingerUnusable
import kotlin.coroutines.resume

enum class Proof { GIVEN, REFUSED, NO_LOCK }

/** Demande à Android si c'est bien la personne : empreinte, ou code du téléphone. Témoin ne voit ni l'un ni l'autre. */
class Owner(private val activity: Activity) {
    /** Empreinte, ou code du téléphone, au choix de la personne. */
    suspend fun prove(title: String): Proof {
        // Seulement s'il n'y a vraiment ni code ni empreinte. Lecteur bloqué après cinq mauvais doigts, protection
        // contre le vol : Android dit aussi « impossible », et n'importe qui passerait. On demande, et il refusera.
        if (!secure()) return Proof.NO_LOCK
        val answer = ask(title, Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
        return if (answer == GIVEN) Proof.GIVEN else Proof.REFUSED
    }

    /**
     * L'empreinte. Le code du téléphone, qu'un proche peut connaître, ne la remplace que si le lecteur ne peut pas
     * servir : absent, sans doigt enregistré, ou près d'être bloqué après trop d'essais (décision D23).
     */
    suspend fun proveByFinger(title: String): Proof {
        if (!secure()) return Proof.NO_LOCK
        val finger = Authenticators.BIOMETRIC_STRONG
        val manager = activity.getSystemService(BiometricManager::class.java)
        if (manager.canAuthenticate(finger) == BiometricManager.BIOMETRIC_SUCCESS) {
            val answer = ask(title, finger)
            if (answer == GIVEN) return Proof.GIVEN
            if (!fingerUnusable(answer)) return Proof.REFUSED
            delay(500) // Android ferme encore la première question : il refuserait la seconde
        }
        note("code du téléphone demandé à sa place")
        return if (ask(title, Authenticators.DEVICE_CREDENTIAL) == GIVEN) Proof.GIVEN else Proof.REFUSED
    }

    private fun note(text: String) { (activity.application as TemoinApp).diagnostics.note("empreinte", text) }

    private fun secure() = activity.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** [GIVEN], ou l'erreur dite par Android. */
    private suspend fun ask(title: String, ways: Int): Int =
        suspendCancellableCoroutine { waiting ->
            val signal = CancellationSignal()
            var refused = 0
            waiting.invokeOnCancellation { signal.cancel() }
            val answer = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = end(GIVEN)
                override fun onAuthenticationFailed() {
                    note("doigt non reconnu")
                    if (ways != Authenticators.BIOMETRIC_STRONG || ++refused < FINGERS || !waiting.isActive) return
                    end(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT)
                    signal.cancel()
                }
                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    if (waiting.isActive) note("sans réponse, erreur $code d'Android")
                    end(code)
                }
                private fun end(result: Int) { if (waiting.isActive) waiting.resume(result) }
            }
            val question = BiometricPrompt.Builder(activity).setTitle(title).setAllowedAuthenticators(ways)
            if (ways and Authenticators.DEVICE_CREDENTIAL == 0) { // Android exige alors un bouton pour renoncer
                val no = activity.getString(R.string.code_cancel)
                question.setNegativeButton(no, activity.mainExecutor) { _, _ ->
                    answer.onAuthenticationError(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, no)
                }
            }
            question.build().authenticate(signal, activity.mainExecutor, answer)
        }

    private companion object {
        const val GIVEN = 0 // aucune erreur d'Android ne porte ce numéro

        /**
         * Doigts refusés avant de passer au code du téléphone. Android bloque le lecteur au cinquième.
         * Android 11 le dit ; Android 17 demande lui-même le code, débloque le lecteur, puis redemande le doigt : qui
         * n'a plus de doigt lisible n'en sortirait jamais (vu le 29/12/2026, téléphones virtuels).
         */
        const val FINGERS = 4
    }
}
