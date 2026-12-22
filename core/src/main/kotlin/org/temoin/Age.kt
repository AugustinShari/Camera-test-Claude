package org.temoin

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.math.ec.rfc7748.X25519
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.Base64

/**
 * Chiffrement au format age v1 (https://age-encryption.org/v1), destinataires X25519.
 * Les fichiers produits se déchiffrent avec l'outil libre « age » (age -d -i cle.txt fichier.age).
 * Le téléphone ne garde que les clés PUBLIQUES : même saisi, il ne peut pas relire ce qu'il a envoyé.
 */
object Age {
    private val rng = SecureRandom()
    private val b64 = Base64.getEncoder().withoutPadding()
    private val b64d = Base64.getDecoder()
    private const val CHUNK = 64 * 1024
    private const val TAG = 16
    /** Taille totale permise. Un en-tête réel fait quelques lignes, une par clé de secours ; un faux, sans fin, remplirait la mémoire. */
    private const val MAX_HEADER = 64 * 1024

    /** Le fichier est chiffré pour une autre clé. */
    class WrongKeyException : IllegalStateException("Aucune clé ne correspond à ce fichier")

    class Identity(val secret: ByteArray) {
        val publicKey: ByteArray = ByteArray(32).also { X25519.generatePublicKey(secret, 0, it, 0) }
        val recipient get() = Bech32.encode("age", publicKey)
        override fun toString() = Bech32.encode("age-secret-key-", secret).uppercase()
    }

    fun generate(): Identity = Identity(ByteArray(32).also { X25519.generatePrivateKey(rng, it) })

    fun parseIdentity(s: String): Identity {
        val (hrp, data) = Bech32.decode(s.trim().lowercase())
        require(hrp == "age-secret-key-" && data.size == 32) { "Clé secrète age invalide" }
        return Identity(data)
    }

    fun parseRecipient(s: String): ByteArray {
        val (hrp, data) = Bech32.decode(s.trim().lowercase())
        require(hrp == "age" && data.size == 32) { "Clé publique age invalide (attendu : age1…)" }
        return data
    }

    fun encrypt(input: InputStream, output: OutputStream, recipients: List<ByteArray>) {
        require(recipients.isNotEmpty())
        val fileKey = ByteArray(16).also(rng::nextBytes)
        val header = StringBuilder("age-encryption.org/v1\n")
        for (r in recipients) {
            val eph = ByteArray(32).also { X25519.generatePrivateKey(rng, it) }
            val ephPub = ByteArray(32).also { X25519.generatePublicKey(eph, 0, it, 0) }
            val shared = ByteArray(32)
            require(X25519.calculateAgreement(eph, 0, r, 0, shared, 0)) { "Clé publique invalide" }
            val wrapKey = hkdf(shared, ephPub + r, "age-encryption.org/v1/X25519", 32)
            val body = aead(true, wrapKey, ByteArray(12), fileKey)
            header.append("-> X25519 ").append(b64.encodeToString(ephPub)).append('\n')
            header.append(wrap(b64.encodeToString(body))).append('\n')
        }
        header.append("---")
        val mac = hmac(hkdf(fileKey, ByteArray(0), "header", 32), header.toString().toByteArray())
        output.write((header.toString() + " " + b64.encodeToString(mac) + "\n").toByteArray())

        val nonce = ByteArray(16).also(rng::nextBytes)
        output.write(nonce)
        val payloadKey = hkdf(fileKey, nonce, "payload", 32)
        val buf = ByteArray(CHUNK)
        var counter = 0L
        var cur = readFull(input, buf)
        while (true) {
            val nextBuf = ByteArray(CHUNK)
            val next = if (cur == CHUNK) readFull(input, nextBuf) else 0
            val last = next == 0
            output.write(aead(true, payloadKey, chunkNonce(counter++, last), buf.copyOf(cur)))
            if (last) break
            System.arraycopy(nextBuf, 0, buf, 0, next); cur = next
        }
        output.flush()
    }

    fun encryptFile(src: File, dst: File, recipients: List<ByteArray>) =
        src.inputStream().buffered().use { i -> dst.outputStream().buffered().use { o -> encrypt(i, o, recipients) } }

    /** Déchiffrement (utilisé par les tests et, plus tard, par l'outil de bureau). */
    fun decrypt(input: InputStream, output: OutputStream, id: Identity) {
        val lines = mutableListOf<String>(); var left = MAX_HEADER
        while (true) {
            val l = readLine(input, if (lines.isEmpty()) 64 else left)
            lines += l; left -= l.length + 1
            // Vérifié avant de lire la suite : un faux fichier sans retour à la ligne remplirait la mémoire.
            require(lines[0] == "age-encryption.org/v1") { "Pas un fichier age" }
            if (l.startsWith("---")) break
            require(left > 0) { "En-tête trop long" }
        }
        var fileKey: ByteArray? = null
        var i = 1
        while (!lines[i].startsWith("---")) {
            val args = lines[i].removePrefix("-> ").split(' ')
            val body = StringBuilder(); i++
            while (true) { val b = lines[i++]; require(!b.startsWith("-")) { "En-tête mal formé" }; body.append(b); if (b.length < 64) break }
            if (args[0] == "X25519" && fileKey == null) {
                val ephPub = b64d.decode(args.getOrElse(1) { "" })
                require(ephPub.size == 32) { "En-tête mal formé" }
                val shared = ByteArray(32)
                if (X25519.calculateAgreement(id.secret, 0, ephPub, 0, shared, 0)) {
                    val wrapKey = hkdf(shared, ephPub + id.publicKey, "age-encryption.org/v1/X25519", 32)
                    fileKey = runCatching { aead(false, wrapKey, ByteArray(12), b64d.decode(body.toString())) }.getOrNull()
                }
            }
        }
        val fk = fileKey ?: throw WrongKeyException()
        val macLine = lines.last()
        val headerBytes = (lines.dropLast(1).joinToString("\n") + "\n---").toByteArray()
        require(hmac(hkdf(fk, ByteArray(0), "header", 32), headerBytes).contentEquals(b64d.decode(macLine.removePrefix("--- ")))) { "En-tête altéré" }
        val nonce = ByteArray(16).also { require(readFull(input, it) == 16) }
        val key = hkdf(fk, nonce, "payload", 32)
        val buf = ByteArray(CHUNK + TAG)
        var counter = 0L
        var cur = readFull(input, buf)
        while (true) {
            val nextBuf = ByteArray(CHUNK + TAG)
            val next = if (cur == CHUNK + TAG) readFull(input, nextBuf) else 0
            val last = next == 0
            output.write(aead(false, key, chunkNonce(counter++, last), buf.copyOf(cur)))
            if (last) break
            System.arraycopy(nextBuf, 0, buf, 0, next); cur = next
        }
    }

    private fun chunkNonce(counter: Long, last: Boolean) = ByteArray(12).also {
        for (k in 0 until 8) it[10 - k] = (counter ushr (8 * k)).toByte()
        it[11] = if (last) 1 else 0
    }

    private fun wrap(s: String): String {
        val parts = s.chunked(64).toMutableList()
        if (s.length % 64 == 0) parts += ""
        return parts.joinToString("\n")
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, len: Int): ByteArray {
        val g = HKDFBytesGenerator(SHA256Digest())
        g.init(HKDFParameters(ikm, salt, info.toByteArray()))
        return ByteArray(len).also { g.generateBytes(it, 0, len) }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = HMac(SHA256Digest()); m.init(KeyParameter(key)); m.update(data, 0, data.size)
        return ByteArray(32).also { m.doFinal(it, 0) }
    }

    private fun aead(enc: Boolean, key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray {
        val c = ChaCha20Poly1305()
        c.init(enc, AEADParameters(KeyParameter(key), 128, nonce))
        val out = ByteArray(c.getOutputSize(data.size))
        val n = c.processBytes(data, 0, data.size, out, 0)
        c.doFinal(out, n)
        return out
    }

    private fun readFull(s: InputStream, b: ByteArray): Int {
        var off = 0
        while (off < b.size) { val n = s.read(b, off, b.size - off); if (n < 0) break; off += n }
        return off
    }

    private fun readLine(s: InputStream, max: Int): String {
        val o = ByteArrayOutputStream()
        while (true) { val c = s.read(); require(c >= 0) { "En-tête tronqué" }; if (c == '\n'.code) break; o.write(c); require(o.size() <= max) { "En-tête trop long" } }
        return o.toString(Charsets.US_ASCII.name())
    }
}

/** Bech32 (BIP-173), utilisé par age pour écrire les clés. */
object Bech32 {
    private const val CS = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private fun polymod(v: IntArray): Int {
        val g = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (x in v) { val b = chk ushr 25; chk = ((chk and 0x1ffffff) shl 5) xor x; for (i in 0..4) if ((b ushr i) and 1 == 1) chk = chk xor g[i] }
        return chk
    }
    private fun expand(h: String) = IntArray(h.length * 2 + 1).also { r -> h.forEachIndexed { i, c -> r[i] = c.code ushr 5; r[i + h.length + 1] = c.code and 31 } }
    private fun convert(data: ByteArray, from: Int, to: Int, pad: Boolean): IntArray {
        var acc = 0; var bits = 0; val out = ArrayList<Int>(); val max = (1 shl to) - 1
        for (b in data) { acc = (acc shl from) or (b.toInt() and ((1 shl from) - 1)); bits += from; while (bits >= to) { bits -= to; out += (acc ushr bits) and max } }
        if (pad && bits > 0) out += (acc shl (to - bits)) and max
        else require(pad || (bits < from && ((acc shl (to - bits)) and max) == 0)) { "Bech32 : remplissage invalide" }
        return out.toIntArray()
    }
    fun encode(hrp: String, data: ByteArray): String {
        val d = convert(data, 8, 5, true)
        val pm = polymod(expand(hrp) + d + IntArray(6)) xor 1
        val chk = IntArray(6) { (pm ushr (5 * (5 - it))) and 31 }
        return hrp + "1" + (d + chk).joinToString("") { CS[it].toString() }
    }
    fun decode(s: String): Pair<String, ByteArray> {
        val pos = s.lastIndexOf('1'); require(pos > 0 && s.length - pos > 6) { "Bech32 invalide" }
        val hrp = s.substring(0, pos)
        val d = s.substring(pos + 1).map { CS.indexOf(it).also { i -> require(i >= 0) { "Caractère Bech32 invalide" } } }.toIntArray()
        require(polymod(expand(hrp) + d) == 1) { "Somme de contrôle Bech32 invalide" }
        val bytes = d.copyOf(d.size - 6).map { it.toByte() }.toByteArray()
        return hrp to convert(bytes, 5, 8, false).map { it.toByte() }.toByteArray()
    }
}
