package org.temoin.essai

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import kotlinx.coroutines.suspendCancellableCoroutine
import org.temoin.essai.stop.fingerLocked
import org.temoin.essai.stop.fingerUnusable
import kotlin.coroutines.resume

/** [NO_LOCK] : ni empreinte ni code sur ce téléphone. [NO_FINGER] : l'empreinte seule ne peut pas servir maintenant. */
enum class Proof { GIVEN, REFUSED, NO_LOCK, NO_FINGER }

/** Demande à Android si c'est bien la personne : empreinte, ou code du téléphone. Témoin ne voit ni l'un ni l'autre. */
class Owner(private val activity: Activity) {
    /**
     * Empreinte, ou code du téléphone, au choix de la personne. Lecteur bloqué par de mauvais doigts, le Galaxy répond
     * « erreur 7 » sans proposer le code : plus rien ne se supprimait (vu le 01/01/2027). Le code seul est redemandé.
     */
    suspend fun prove(title: String): Proof {
        // Seulement s'il n'y a vraiment ni code ni empreinte. Lecteur bloqué après cinq mauvais doigts, protection
        // contre le vol : Android dit aussi « impossible », et n'importe qui passerait. On demande, et il décide.
        if (!secure()) return Proof.NO_LOCK
        var answer = ask(title, Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
        if (fingerLocked(answer)) {
            note("lecteur bloqué : le code du téléphone seul est demandé")
            answer = ask(title, Authenticators.DEVICE_CREDENTIAL)
        }
        return if (answer == GIVEN) Proof.GIVEN else Proof.REFUSED
    }

    /**
     * L'empreinte et rien d'autre (décision D23) : un proche peut connaître le code du téléphone. Lecteur bloqué par de
     * mauvais doigts, Android 17 demande de lui-même ce code, mais seulement pour débloquer : il veut ensuite le doigt.
     * [instead] : le bouton de qui ne donne pas son doigt.
     */
    suspend fun proveByFinger(title: String, instead: Int = R.string.code_cancel): Proof {
        val finger = Authenticators.BIOMETRIC_STRONG
        val manager = activity.getSystemService(BiometricManager::class.java)
        val usable = manager.canAuthenticate(finger)
        if (usable != BiometricManager.BIOMETRIC_SUCCESS) {
            note("ne peut pas servir, réponse $usable d'Android")
            return Proof.NO_FINGER
        }
        val answer = ask(title, finger, instead)
        return if (answer == GIVEN) Proof.GIVEN else if (fingerUnusable(answer)) Proof.NO_FINGER else Proof.REFUSED
    }

    private fun note(text: String) { (activity.application as TemoinApp).diagnostics.note("empreinte", text) }

    private fun secure() = activity.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** [GIVEN], ou l'erreur dite par Android. */
    private suspend fun ask(title: String, ways: Int, instead: Int = R.string.code_cancel): Int =
        suspendCancellableCoroutine { waiting ->
            val signal = CancellationSignal()
            waiting.invokeOnCancellation { signal.cancel() }
            val answer = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val how = result.authenticationType
                    if (how == BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL &&
                        ways == Authenticators.BIOMETRIC_STRONG
                    ) { // seul le doigt était demandé
                        note("code du téléphone donné à la place du doigt : refusé")
                        end(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)
                    } else end(GIVEN)
                }
                override fun onAuthenticationFailed() = note("doigt non reconnu")
                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    if (waiting.isActive) note("sans réponse, erreur $code d'Android")
                    end(code)
                }
                private fun end(result: Int) { if (waiting.isActive) waiting.resume(result) }
            }
            val question = BiometricPrompt.Builder(activity).setTitle(title).setAllowedAuthenticators(ways)
            if (ways and Authenticators.DEVICE_CREDENTIAL == 0) { // Android exige alors un bouton pour renoncer
                val no = activity.getString(instead)
                question.setNegativeButton(no, activity.mainExecutor) { _, _ ->
                    answer.onAuthenticationError(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, no)
                }
            }
            question.build().authenticate(signal, activity.mainExecutor, answer)
        }

    private companion object {
        const val GIVEN = 0 // aucune erreur d'Android ne porte ce numéro
    }
}
