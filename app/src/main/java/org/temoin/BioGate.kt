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
    /** [UNAVAILABLE] : capteur présent mais bloqué ou défaillant (trop d'essais, mise à jour…) : on attend, jamais de repli. */
    enum class State { READY, NOT_ENROLLED, NO_SENSOR, UNAVAILABLE, NO_LOCK }

    private const val ALIAS = "temoin_empreinte"
    const val FAILED = "Vérification impossible, réessayez"
    internal const val BLOCKED = "Lecteur d'empreinte momentanément bloqué (trop d'essais ?). Réessayez dans quelques minutes."

    fun state(c: Context): State {
        val bm = c.getSystemService(BiometricManager::class.java)
        return when (bm.canAuthenticate(BIOMETRIC_STRONG)) {
            BiometricManager.BIOMETRIC_SUCCESS -> State.READY
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> State.NOT_ENROLLED
            // Repli sur le code du téléphone UNIQUEMENT si aucun capteur n'existe (jamais quand il est bloqué par des essais ratés).
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                if (bm.canAuthenticate(DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS) State.NO_SENSOR else State.NO_LOCK
            else -> State.UNAVAILABLE
        }
    }

    fun enrollIntent(): Intent = Intent(AndroidSettings.ACTION_BIOMETRIC_ENROLL)
        .putExtra(AndroidSettings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, BIOMETRIC_STRONG)

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun existingKey(): SecretKey? = (keyStore().getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey

    private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            .setInvalidatedByBiometricEnrollment(true)
            .build())
    }.generateKey()

    private fun cipher(key: SecretKey): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }

    /** Nouvelle référence des empreintes du téléphone, après vérification du code d'arrêt actuel. */
    fun renewKey() { runCatching { keyStore().deleteEntry(ALIAS) }; createKey() }

    /**
     * Vrai s'il faut d'abord le code d'arrêt actuel : une empreinte a été ajoutée ou retirée (la clé liée aux empreintes
     * a été détruite par Android), l'état des empreintes est inconnu, ou le téléphone n'a pas de capteur (son code
     * de verrouillage peut être connu d'un proche, le code d'arrêt sert alors de seconde preuve).
     */
    fun needsOldCode(c: Context): Boolean {
        val s = Settings(c)
        if (s.stopPin.isEmpty()) return false
        return when (state(c)) {
            // Clé absente (jamais créée, ou effacée parce que le verrouillage du téléphone a été retiré) ou invalidée : empreintes
            // non reconnues, donc le code d'arrêt actuel d'abord. Dans le doute, toujours le demander.
            State.READY -> runCatching { existingKey()?.let { cipher(it) } != null }.getOrDefault(false).not()
            State.NO_SENSOR -> true
            else -> false
        }
    }

    /** Clé utilisable, créée à la première utilisation (aucun code d'arrêt encore) ou renouvelée si elle est invalide. */
    private fun readyCipher(c: Context): Cipher {
        val s = Settings(c)
        existingKey()?.let { k -> try { return cipher(k) } catch (e: Exception) { if (s.stopPin.isNotEmpty()) throw IllegalStateException("vérifiez d'abord votre code d'arrêt") } }
        renewKey()
        return cipher(existingKey()!!)
    }

    fun authenticate(a: Activity, title: String, subtitle: String, onOk: () -> Unit, onFail: (String) -> Unit) {
        val st = state(a)
        val b = BiometricPrompt.Builder(a).setTitle(title).setSubtitle(subtitle).setConfirmationRequired(true)
        val cancel = CancellationSignal()
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                // Preuve cryptographique : la clé n'est utilisable qu'après une vraie validation par le téléphone.
                val proven = result.cryptoObject?.cipher?.let { c -> runCatching { c.doFinal(ByteArray(16)) }.isSuccess } ?: (st == State.NO_SENSOR)
                if (proven) onOk() else onFail(FAILED)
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
                    .build().authenticate(BiometricPrompt.CryptoObject(readyCipher(a)), cancel, a.mainExecutor, cb)
                // Téléphone sans capteur d'empreinte : le code de verrouillage du téléphone, lui aussi vérifié par le système.
                State.NO_SENSOR -> b.setAllowedAuthenticators(DEVICE_CREDENTIAL).build().authenticate(cancel, a.mainExecutor, cb)
                State.NOT_ENROLLED -> onFail("Ajoutez d'abord une empreinte dans les réglages du téléphone")
                State.UNAVAILABLE -> onFail(BLOCKED)
                State.NO_LOCK -> onFail("Activez d'abord un verrouillage d'écran dans les réglages du téléphone")
            }
        }.onFailure { onFail("Empreinte indisponible : ${it.message}") }
    }
}

/** Verrou prêt à l'emploi dans un écran Compose : gate.run("Modifier le code d'arrêt") { … }. */
class Gate internal constructor(private val start: (String, () -> Unit) -> Unit) {
    fun run(action: String, onOk: () -> Unit) = start(action, onOk)

    /** Empreinte seulement si [locked] (app déjà configurée) : le tout premier réglage reste direct. */
    fun runIf(locked: Boolean, action: String, onOk: () -> Unit) = if (locked) start(action, onOk) else onOk()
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
            title = "Votre code d'arrêt d'abord",
            message = if (act != null && BioGate.state(act) == BioGate.State.NO_SENSOR) "Ce téléphone n'a pas de lecteur d'empreinte : votre code d'arrêt est demandé en plus du code du téléphone."
                else "Les empreintes enregistrées dans ce téléphone ont changé depuis la dernière fois. Par sécurité, saisissez votre code d'arrêt actuel.",
            confirm = "Continuer",
            onDismiss = { askOld = null },
            onPin = { pin ->
                if (act != null && pin == Settings(act).stopPin) {
                    askOld = null
                    if (BioGate.state(act) == BioGate.State.READY) runCatching { BioGate.renewKey() }
                    prompt(action, onOk); null
                }
                // Code de contrainte : accepté par le bouton rouge, il se trahirait en étant refusé ici. Même suite que s'il était juste, mais rien ne change jamais :
                // un lecteur bloqué, ou, sans lecteur, le code du téléphone demandé puis une vérification qui échoue.
                else if (act != null && Settings(act).duressPin.let { it.isNotEmpty() && it == pin }) {
                    askOld = null
                    if (BioGate.state(act) == BioGate.State.NO_SENSOR) prompt(action) { message(BioGate.FAILED) } else message(BioGate.BLOCKED)
                    null
                }
                else "Code incorrect"
            })
    }

    return remember(act) {
        Gate { action, onOk ->
            val a = act ?: return@Gate
            when {
                BioGate.state(a) == BioGate.State.NOT_ENROLLED -> enroll = true
                BioGate.needsOldCode(a) -> askOld = action to onOk
                else -> prompt(action, onOk)
            }
        }
    }
}
