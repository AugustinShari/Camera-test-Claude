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

    /** Tiré au sort une fois : reconnaît les demandes de filmer venues de Témoin (voir MainActivity.recordIntent). */
    val triggerToken: String
        get() = synchronized(Settings::class.java) {
            p.getString("jeton", null) ?: ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }.also { p.edit().putString("jeton", it).commit() }
        }

    var webdavUrl: String
        get() = p.getString("webdav_url", "") ?: ""
        set(v) = p.edit().putString("webdav_url", v.trim().trimEnd('/')).apply()
    var webdavUser: String
        get() = p.getString("webdav_user", "") ?: ""
        set(v) = p.edit().putString("webdav_user", v.trim()).apply()
    var webdavPassword: String
        get() = p.getString("webdav_pass", null)?.let { decrypt(it) } ?: ""
        set(v) = p.edit().putString("webdav_pass", encrypt(v)).apply()
    /** Empreinte SHA-256 du certificat auto-signé du NAS, vérifiée par l'utilisateur. */
    var webdavPin: String
        get() = p.getString("webdav_pin", "") ?: ""
        set(v) = p.edit().putString("webdav_pin", v.trim()).apply()
    var segmentSeconds: Int
        get() = p.getInt("segment_s", 2)
        set(v) = p.edit().putInt("segment_s", v.coerceIn(1, 6)).apply()
    var deleteAfterUpload: Boolean
        get() = p.getBoolean("delete_after", false)
        set(v) = p.edit().putBoolean("delete_after", v).apply()
    /** Profil d'utilisation choisi (Q2D) : "" tant qu'aucun n'a été choisi. */
    var profile: String
        get() = p.getString("profile", "") ?: ""
        set(v) = p.edit().putString("profile", v).apply()

    /** Double caméra avant + arrière (Q15A), si le téléphone le permet. */
    var dualCamera: Boolean
        get() = p.getBoolean("dual", false)
        set(v) = p.edit().putBoolean("dual", v).apply()
    var useFrontCamera: Boolean
        get() = p.getBoolean("front", false)
        set(v) = p.edit().putBoolean("front", v).apply()

    // --- Chiffrement de bout en bout (Q23) : seules des clés PUBLIQUES age sont gardées sur le téléphone ---
    var ageRecipients: List<String>
        get() = (p.getString("age_recipients", "") ?: "").lines().map { it.trim().lowercase() }.filter { it.startsWith("age1") } // une majuscule ajoutée par le clavier ne doit pas désactiver le chiffrement en silence
        set(v) = p.edit().putString("age_recipients", v.joinToString("\n")).apply()
    val encrypt get() = ageRecipients.isNotEmpty()

    // --- Version légère d'abord (Q22) ---
    var lightFirst: Boolean
        get() = p.getBoolean("light_first", true)
        set(v) = p.edit().putBoolean("light_first", v).apply()
    var fullOnMobile: Boolean
        get() = p.getBoolean("full_on_mobile", false)
        set(v) = p.edit().putBoolean("full_on_mobile", v).apply()

    // --- Stockage compatible S3 (Q19C) : MinIO, Garage, Backblaze B2, Cloudflare R2, AWS… ---
    var s3Endpoint: String
        get() = p.getString("s3_endpoint", "") ?: ""
        set(v) = p.edit().putString("s3_endpoint", v.trim().trimEnd('/')).apply()
    var s3Region: String
        get() = p.getString("s3_region", "us-east-1") ?: "us-east-1"
        set(v) = p.edit().putString("s3_region", v.trim().ifEmpty { "us-east-1" }).apply()
    var s3Bucket: String
        get() = p.getString("s3_bucket", "") ?: ""
        set(v) = p.edit().putString("s3_bucket", v.trim()).apply()
    var s3AccessKey: String
        get() = p.getString("s3_access", "") ?: ""
        set(v) = p.edit().putString("s3_access", v.trim()).apply()
    var s3SecretKey: String
        get() = p.getString("s3_secret", null)?.let { decrypt(it) } ?: ""
        set(v) = p.edit().putString("s3_secret", encrypt(v)).apply()

    // --- Protection de l'arrêt (Q10) et alerte aux proches (Q11) ---
    var stopPin: String
        get() = p.getString("stop_pin", "") ?: ""
        set(v) = p.edit().putString("stop_pin", v.filter { it.isDigit() }).apply()
    var duressPin: String
        get() = p.getString("duress_pin", "") ?: ""
        set(v) = p.edit().putString("duress_pin", v.filter { it.isDigit() }).apply()
    var alertNumbers: String
        get() = p.getString("alert_numbers", "") ?: ""
        set(v) = p.edit().putString("alert_numbers", v.trim()).apply()
    /** Noms des proches, dans le même ordre que [alertNumbers] (affichage seulement). */
    var alertNames: List<String>
        get() = (p.getString("alert_names", "") ?: "").lines().filter { it.isNotBlank() }
        set(v) = p.edit().putString("alert_names", v.joinToString("\n")).apply()
    var alertMessage: String
        get() = p.getString("alert_msg", null) ?: "J'ai besoin d'aide, je filme ce qui se passe. Ma position :"
        set(v) = p.edit().putString("alert_msg", v).apply()

    // --- Horodatage certifié (Q24) : autorité gratuite ---
    var tsaUrl: String
        get() = p.getString("tsa_url", null) ?: "https://freetsa.org/tsr"
        set(v) = p.edit().putString("tsa_url", v.trim()).apply()

    // --- Logiciel d'ordinateur Témoin, en pair à pair sur le réseau local ---
    var pcUrl: String
        get() = p.getString("pc_url", "") ?: ""
        set(v) = p.edit().putString("pc_url", v.trim().trimEnd('/')).apply()
    /** Autres adresses du même ordinateur (Wi-Fi local, Tailscale) : la première qui répond est utilisée. */
    var pcAltUrls: List<String>
        get() = (p.getString("pc_alt", "") ?: "").lines().filter { it.startsWith("https://") }
        set(v) = p.edit().putString("pc_alt", v.joinToString("\n")).apply()
    var pcUser: String
        get() = p.getString("pc_user", "temoin") ?: "temoin"
        set(v) = p.edit().putString("pc_user", v.trim()).apply()
    var pcPassword: String
        get() = p.getString("pc_pass", null)?.let { decrypt(it) } ?: ""
        set(v) = p.edit().putString("pc_pass", encrypt(v)).apply()
    var pcPin: String
        get() = p.getString("pc_pin", "") ?: ""
        set(v) = p.edit().putString("pc_pin", v.trim()).apply()
    /** L'ordinateur relié assemble lui-même les morceaux (annoncé par le logiciel à partir de la version 1.3). */
    var pcAssembles: Boolean
        get() = p.getBoolean("pc_assembles", false)
        set(v) = p.edit().putBoolean("pc_assembles", v).apply()

    /** Change dès qu'une destination est modifiée, sans rien déchiffrer : permet de garder les connexions ouvertes. */
    fun destinationSignature(): String = listOf("webdav_url", "webdav_user", "webdav_pass", "webdav_pin", "s3_endpoint", "s3_region", "s3_bucket",
        "s3_access", "s3_secret", "pc_url", "pc_alt", "pc_user", "pc_pass", "pc_pin").joinToString("|") { p.getString(it, "") ?: "" }

    /**
     * Destinations dont l'appareil a été remplacé depuis la dernière fois (nouvel ordinateur, autre NAS, autre stockage) :
     * les anciennes marques « reçu » ne valent plus rien pour lui.
     */
    fun replacedDestinations(): List<String> {
        val now = buildMap {
            if (webdavConfigured) put("webdav", "$webdavPin|${Tls.hostOf(webdavUrl)}")
            if (pcConfigured) put("pc", "$pcPin|${Tls.hostOf(pcUrl)}")
            if (s3Configured) put("s3", "|${Tls.hostOf(s3Endpoint)}/$s3Bucket")
        }
        return now.filter { (id, who) ->
            val old = p.getString("identity_$id", null)
            if (old != who) p.edit().putString("identity_$id", who).apply()
            old != null && !Destination.sameServer(old, who)
        }.keys.toList()
    }

    val pcConfigured get() = pcUrl.startsWith("https://")

    /**
     * Vrai dès que l'app est configurée (destination, code ou clé) : tout réglage sensible (destinations, clés de
     * chiffrement, codes, proches à alerter) demande alors l'empreinte. Au tout premier réglage, rien à protéger encore.
     */
    val sensitive get() = storageConfigured || encrypt || stopPin.isNotEmpty()

    /** Destination retirée : ses identifiants et sa confiance (certificat) sont effacés du téléphone. */
    fun removeDestination(id: String) {
        when (id) {
            "webdav" -> { webdavUrl = ""; webdavUser = ""; webdavPassword = ""; webdavPin = "" }
            "pc" -> { pcUrl = ""; pcAltUrls = emptyList(); pcPassword = ""; pcPin = "" }
            "s3" -> { s3Endpoint = ""; s3Bucket = ""; s3AccessKey = ""; s3SecretKey = "" }
        }
    }

    val webdavConfigured get() = webdavUrl.startsWith("https://") || webdavUrl.startsWith("http://")
    val s3Configured get() = s3Endpoint.startsWith("http") && s3Bucket.isNotEmpty() && s3AccessKey.isNotEmpty() &&
        runCatching { java.net.URI(s3Endpoint).host != null }.getOrDefault(false)
    val storageConfigured get() = webdavConfigured || s3Configured || pcConfigured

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
