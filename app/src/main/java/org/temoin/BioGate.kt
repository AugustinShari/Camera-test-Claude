package org.temoin

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.provider.Settings as AndroidSettings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.activity.compose.LocalActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Verrou par empreinte pour les réglages sensibles (code d'arrêt, code de contrainte, chiffrement, destinations).
 * L'empreinte est lue et vérifiée par le TÉLÉPHONE (système Android et puce sécurisée) : l'app n'y a jamais accès,
 * elle reçoit seulement « validé » ou « refusé ».
 *
 * La validation débloque une clé du Keystore liée aux empreintes enregistrées : si quelqu'un ajoute SON empreinte au
 * téléphone, cette clé est détruite par Android et l'app redemande d'abord le code d'arrêt actuel.
 */
object BioGate {
    enum class State { READY, NOT_ENROLLED, NO_SENSOR, NO_LOCK }

    private const val ALIAS = "temoin_empreinte"

    fun state(c: Context): State {
        val bm = c.getSystemService(BiometricManager::class.java)
        return when (bm.canAuthenticate(BIOMETRIC_STRONG)) {
            BiometricManager.BIOMETRIC_SUCCESS -> State.READY
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> State.NOT_ENROLLED
            else -> if (bm.canAuthenticate(DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS) State.NO_SENSOR else State.NO_LOCK
        }
    }

    fun enrollIntent(): Intent = Intent(AndroidSettings.ACTION_BIOMETRIC_ENROLL)
        .putExtra(AndroidSettings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, BIOMETRIC_STRONG)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true)
                .build())
        }.generateKey()
    }

    private fun cipher(): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }

    fun resetKey() = runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }

    /** Vrai si une empreinte a été ajoutée ou retirée sur le téléphone depuis la dernière validation. */
    fun enrollmentChanged(c: Context): Boolean {
        if (state(c) != State.READY) return false
        return try { cipher(); false } catch (e: KeyPermanentlyInvalidatedException) { true } catch (e: Exception) { resetKey(); false }
    }

    fun authenticate(a: Activity, title: String, subtitle: String, onOk: () -> Unit, onFail: (String) -> Unit) {
        val st = state(a)
        val b = BiometricPrompt.Builder(a).setTitle(title).setSubtitle(subtitle).setConfirmationRequired(true)
        val cancel = CancellationSignal()
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                // Preuve cryptographique : la clé n'est utilisable qu'après une vraie validation par le téléphone.
                val proven = result.cryptoObject?.cipher?.let { c -> runCatching { c.doFinal(ByteArray(16)) }.isSuccess } ?: (st == State.NO_SENSOR)
                if (proven) onOk() else onFail("Vérification impossible, réessayez")
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                val cancelled = errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                onFail(if (cancelled) "" else errString?.toString() ?: "Vérification refusée")
            }
        }
        runCatching {
            when (st) {
                State.READY -> b.setAllowedAuthenticators(BIOMETRIC_STRONG)
                    .setNegativeButton("Annuler", a.mainExecutor) { _, _ -> cancel.cancel() }
                    .build().authenticate(BiometricPrompt.CryptoObject(cipher()), cancel, a.mainExecutor, cb)
                // Téléphone sans capteur d'empreinte : le code de verrouillage du téléphone, lui aussi vérifié par le système.
                State.NO_SENSOR -> b.setAllowedAuthenticators(DEVICE_CREDENTIAL).build().authenticate(cancel, a.mainExecutor, cb)
                State.NOT_ENROLLED -> onFail("Ajoutez d'abord une empreinte dans les réglages du téléphone")
                State.NO_LOCK -> onFail("Activez d'abord un verrouillage d'écran dans les réglages du téléphone")
            }
        }.onFailure { onFail("Empreinte indisponible : ${it.message}") }
    }
}

/** Verrou prêt à l'emploi dans un écran Compose : gate.run("Modifier le code d'arrêt") { … }. */
class Gate internal constructor(private val start: (String, () -> Unit) -> Unit) {
    fun run(action: String, onOk: () -> Unit) = start(action, onOk)
}

@Composable
fun rememberGate(onMessage: (String) -> Unit): Gate {
    val act = LocalActivity.current
    var enroll by remember { mutableStateOf(false) }
    var askOld by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val message by rememberUpdatedState(onMessage)

    fun prompt(action: String, onOk: () -> Unit) {
        val a = act ?: return
        BioGate.authenticate(a, "Confirmez votre identité", action, onOk) { msg -> if (msg.isNotEmpty()) message(msg) }
    }

    if (enroll) AlertDialog(onDismissRequest = { enroll = false },
        title = { Text("Empreinte nécessaire") },
        text = { Text("Pour protéger vos codes, Témoin demande l'empreinte digitale enregistrée dans ce téléphone. Aucune n'est enregistrée pour l'instant : ajoutez-la dans les réglages du téléphone, puis recommencez.") },
        confirmButton = { TextButton(onClick = { enroll = false; act?.let { a -> runCatching { a.startActivity(BioGate.enrollIntent()) } } }) { Text("Ajouter une empreinte") } },
        dismissButton = { TextButton(onClick = { enroll = false }) { Text("Plus tard") } })

    askOld?.let { (action, onOk) ->
        PinDialog(
            title = "Nouvelle empreinte détectée",
            message = "Une empreinte a été ajoutée ou retirée sur ce téléphone. Par sécurité, saisissez d'abord votre code d'arrêt actuel.",
            confirm = "Continuer",
            onDismiss = { askOld = null },
            onPin = { pin ->
                if (act != null && pin == Settings(act).stopPin) { askOld = null; BioGate.resetKey(); prompt(action, onOk); null }
                else "Code incorrect"
            })
    }

    return remember(act) {
        Gate { action, onOk ->
            val a = act ?: return@Gate
            when {
                BioGate.state(a) == BioGate.State.NOT_ENROLLED -> enroll = true
                BioGate.enrollmentChanged(a) -> if (Settings(a).stopPin.isNotEmpty()) askOld = action to onOk else { BioGate.resetKey(); prompt(action, onOk) }
                else -> prompt(action, onOk)
            }
        }
    }
}
