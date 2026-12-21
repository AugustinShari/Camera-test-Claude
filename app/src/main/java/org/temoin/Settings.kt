package org.temoin

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Réglages de l'app. Le mot de passe du stockage est chiffré par une clé du Keystore Android. */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var webdavUrl: String
        get() = p.getString("webdav_url", "") ?: ""
        set(v) = p.edit().putString("webdav_url", v.trim().trimEnd('/')).apply()
    var webdavUser: String
        get() = p.getString("webdav_user", "") ?: ""
        set(v) = p.edit().putString("webdav_user", v.trim()).apply()
    var webdavPassword: String
        get() = p.getString("webdav_pass", null)?.let { decrypt(it) } ?: ""
        set(v) = p.edit().putString("webdav_pass", encrypt(v)).apply()
    var segmentSeconds: Int
        get() = p.getInt("segment_s", 2)
        set(v) = p.edit().putInt("segment_s", v.coerceIn(1, 6)).apply()
    var deleteAfterUpload: Boolean
        get() = p.getBoolean("delete_after", false)
        set(v) = p.edit().putBoolean("delete_after", v).apply()
    var useFrontCamera: Boolean
        get() = p.getBoolean("front", false)
        set(v) = p.edit().putBoolean("front", v).apply()

    val storageConfigured get() = webdavUrl.startsWith("https://") || webdavUrl.startsWith("http://")

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = runCatching {
        val all = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        String(c.doFinal(all, 12, all.size - 12))
    }.getOrNull()

    companion object { private const val ALIAS = "temoin_settings" }
}
