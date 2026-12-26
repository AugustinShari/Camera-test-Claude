package org.temoin.desktop

import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Avis chiffré pour un téléphone, à la norme Web Push : contenu lisible par lui seul (RFC 8291), signé par cet ordinateur (RFC 8292).
 * Contrôlé avec l'exemple officiel de la RFC 8291 (WebPushTest). Uniquement les fonctions de chiffrement de Java.
 */
object WebPush {
    class Phone(val url: String, val key: ByteArray, val auth: ByteArray)

    private val b64: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    fun text(b: ByteArray): String = b64.encodeToString(b)
    fun bytes(s: String): ByteArray = Base64.getUrlDecoder().decode(s.trimEnd('='))

    private val curve: ECParameterSpec = AlgorithmParameters.getInstance("EC").run { init(ECGenParameterSpec("secp256r1")); getParameterSpec(ECParameterSpec::class.java) }
    fun newKeys(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    /** Point de la courbe, en 65 octets non compressés. */
    fun raw(k: PublicKey): ByteArray = (k as ECPublicKey).w.let { byteArrayOf(4) + fixed(it.affineX) + fixed(it.affineY) }
    private fun fixed(n: BigInteger): ByteArray = n.toByteArray().let { b -> ByteArray(32).also { b.copyInto(it, maxOf(0, 32 - b.size), maxOf(0, b.size - 32)) } }

    /** Refuse un point qui n'est pas sur la courbe : il servirait à deviner une clé. */
    fun publicKey(raw: ByteArray): PublicKey {
        require(raw.size == 65 && raw[0].toInt() == 4) { "clé illisible" }
        val x = BigInteger(1, raw.copyOfRange(1, 33)); val y = BigInteger(1, raw.copyOfRange(33, 65)); val p = (curve.curve.field as java.security.spec.ECFieldFp).p
        require(x < p && y < p && y.modPow(BigInteger.TWO, p) == (x.modPow(BigInteger.valueOf(3), p) + curve.curve.a * x + curve.curve.b).mod(p)) { "clé hors de la courbe" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve))
    }

    private fun hmac(key: ByteArray, vararg data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); data.forEach(::update); doFinal() }

    /** RFC 8291. [salt] et [once] : tirés au sort à chaque envoi, fixés seulement pour l'exemple officiel. */
    fun encrypt(content: ByteArray, to: Phone, salt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }, once: KeyPair = newKeys()): ByteArray {
        val mine = raw(once.public); val one = byteArrayOf(1)
        val shared = KeyAgreement.getInstance("ECDH").run { init(once.private); doPhase(publicKey(to.key), true); generateSecret() }
        val ikm = hmac(hmac(to.auth, shared), "WebPush: info\u0000".toByteArray(), to.key, mine, one)
        val prk = hmac(salt, ikm)
        val key = hmac(prk, "Content-Encoding: aes128gcm\u0000".toByteArray(), one).copyOf(16)
        val nonce = hmac(prk, "Content-Encoding: nonce\u0000".toByteArray(), one).copyOf(12)
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)); doFinal(content + 2) }
        return ByteBuffer.allocate(21 + mine.size + sealed.size).put(salt).putInt(4096).put(mine.size.toByte()).put(mine).put(sealed).array()
    }

    /** RFC 8292, sans rien dire de la personne : prouve que l'avis vient de l'ordinateur auquel ce téléphone a donné son adresse. */
    fun authorization(url: String, keys: KeyPair, nowS: Long = System.currentTimeMillis() / 1000): String {
        val u = URI(url)
        val claim = """{"aud":"${u.scheme}://${u.authority}","exp":${nowS + 12 * 3600},"sub":"mailto:personne@temoin.invalid"}"""
        val head = text("""{"typ":"JWT","alg":"ES256"}""".toByteArray()) + "." + text(claim.toByteArray())
        return "vapid t=$head.${text(sign(head.toByteArray(), keys.private))}, k=${text(raw(keys.public))}"
    }
    private fun sign(b: ByteArray, k: PrivateKey): ByteArray = Signature.getInstance("SHA256withECDSAinP1363Format").run { initSign(k); update(b); sign() }

    /** Envoie ; renvoie le code de réponse (201 : accepté ; 404 ou 410 : ce téléphone n'écoute plus). */
    fun send(content: ByteArray, to: Phone, keys: KeyPair): Int {
        val body = encrypt(content, to)
        val c = URI(to.url).toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.instanceFollowRedirects = false; c.connectTimeout = 15_000; c.readTimeout = 15_000
            c.setRequestProperty("Authorization", authorization(to.url, keys)); c.setRequestProperty("Content-Encoding", "aes128gcm")
            c.setRequestProperty("Content-Type", "application/octet-stream"); c.setRequestProperty("TTL", "604800"); c.setRequestProperty("Urgency", "high")
            c.setFixedLengthStreamingMode(body.size); c.outputStream.use { it.write(body) }
            return c.responseCode
        } finally { c.disconnect() }
    }
}
