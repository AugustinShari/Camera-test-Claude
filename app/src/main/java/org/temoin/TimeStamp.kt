package org.temoin

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.tsp.TSPAlgorithms
import org.bouncycastle.tsp.TSPException
import org.bouncycastle.tsp.TimeStampRequest
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampResponse
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Horodatage certifié RFC 3161 (Q24) du manifeste final : une autorité tierce et gratuite atteste
 * que ces empreintes existaient à cette date. Vérification : openssl ts -verify -data manifest.json -in manifest.tsr …
 */
object TimeStamp {
    private const val MAX = 200_000L
    fun request(hash: ByteArray): TimeStampRequest = TimeStampRequestGenerator().apply { setCertReq(true) }
        .generate(TSPAlgorithms.SHA256, hash, BigInteger(64, SecureRandom()))

    /** Écrit manifest.tsr à côté du manifeste ; renvoie le fichier, ou lève une erreur. */
    fun stampFile(tsaUrl: String, manifest: File): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(manifest.readBytes())
        val req = request(hash)
        val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
        val body = http.newCall(Request.Builder().url(tsaUrl)
            .post(req.encoded.toRequestBody("application/timestamp-query".toMediaType())).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Autorité d'horodatage : HTTP ${r.code}")
            r.body!!.source().let { if (it.request(MAX + 1)) throw IOException("Autorité d'horodatage : réponse trop longue"); it.readByteArray() }
        }
        val resp = TimeStampResponse(body)
        // Un refus de l'autorité arrive sans jeton : validate() ne le signale pas, il faut le vérifier soi-même.
        if (resp.timeStampToken == null) throw IOException("Autorité d'horodatage : refus (statut ${resp.status}${resp.statusString?.let { " : $it" } ?: ""})")
        resp.validate(req) // vérifie que la réponse correspond bien à notre empreinte
        // Une signature fausse rendrait la prise douteuse pour toujours, puisque ce fichier n'est jamais redemandé : la refuser ici.
        val token = resp.timeStampToken
        val signer = token.certificates.getMatches(null).filterIsInstance<X509CertificateHolder>().firstOrNull { token.sid.match(it) } ?: throw IOException("Autorité d'horodatage : certificat absent")
        // Fournisseur livré avec l'app : tous les téléphones connaissent ainsi les mêmes sortes de signatures.
        try { token.validate(JcaSimpleSignerInfoVerifierBuilder().setProvider(BouncyCastleProvider()).build(signer)) } catch (e: TSPException) { throw IOException("Autorité d'horodatage : signature fausse", e) }
        val out = File(manifest.parentFile, manifest.nameWithoutExtension + ".tsr")
        File(manifest.parentFile, manifest.nameWithoutExtension + ".tsr.part").apply { writeBytes(resp.encoded) }.renameTo(out)
        return out
    }
}
