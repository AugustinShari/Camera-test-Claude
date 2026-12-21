package org.temoin

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Envoi vers un stockage compatible S3 (signature AWS v4, adressage par chemin) :
 * MinIO ou Garage sur un NAS, Backblaze B2, Cloudflare R2, Wasabi, AWS…
 * Une clé d'accès limitée à l'écriture (PutObject) suffit et protège la copie distante.
 */
class S3Client(endpoint: String, private val region: String, private val bucket: String,
               private val accessKey: String, private val secretKey: String) : Destination {
    override val id = "s3"
    override val label = "S3"
    private val base = endpoint.trimEnd('/')
    override val host: String = runCatching { URI(base).let { u -> (u.host ?: "") + if (u.port == -1) "" else ":${u.port}" } }.getOrDefault("")
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    /** Envoi en flux : jamais le fichier entier en mémoire (le fichier complet peut peser des Go). */
    override fun put(remotePath: String, file: File) =
        send(remotePath, ProofChain.sha256(file).joinToString("") { "%02x".format(it) }, file.asRequestBody("application/octet-stream".toMediaType()))

    private fun put(remotePath: String, body: ByteArray) =
        send(remotePath, sha256Hex(body), body.toRequestBody("application/octet-stream".toMediaType()))

    private fun send(remotePath: String, hash: String, body: okhttp3.RequestBody) {
        val uri = "/" + bucket + "/" + remotePath.split('/').joinToString("/") { encode(it) }
        val amzDate = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val auth = authorization("PUT", host, uri, hash, amzDate, region, accessKey, secretKey)
        val req = Request.Builder().url(base + uri)
            .header("x-amz-date", amzDate).header("x-amz-content-sha256", hash).header("Authorization", auth)
            .put(body).build()
        http.newCall(req).execute().use { r -> if (!r.isSuccessful) throw HttpException(r.code, "S3 PUT : HTTP ${r.code} ${r.body?.string()?.take(200)}") }
    }

    override fun test(): String = runCatching {
        put("${WebDavClient.ROOT}/test-connexion.txt", "Témoin : connexion OK".toByteArray())
        "Connexion S3 réussie : fichier test écrit dans $bucket/${WebDavClient.ROOT}/"
    }.getOrElse { "Échec S3 : ${it.message}" }

    companion object {
        /** Signature AWS v4 pour une requête sans paramètres (fonction pure, testée contre botocore). */
        fun authorization(method: String, host: String, canonicalUri: String, payloadHash: String, amzDate: String,
                          region: String, accessKey: String, secretKey: String): String {
            val date = amzDate.substring(0, 8)
            val signed = "host;x-amz-content-sha256;x-amz-date"
            val canonical = "$method\n$canonicalUri\n\nhost:$host\nx-amz-content-sha256:$payloadHash\nx-amz-date:$amzDate\n\n$signed\n$payloadHash"
            val scope = "$date/$region/s3/aws4_request"
            val toSign = "AWS4-HMAC-SHA256\n$amzDate\n$scope\n${sha256Hex(canonical.toByteArray())}"
            var k = hmac("AWS4$secretKey".toByteArray(), date)
            for (part in listOf(region, "s3", "aws4_request")) k = hmac(k, part)
            val sig = hmac(k, toSign).joinToString("") { "%02x".format(it) }
            return "AWS4-HMAC-SHA256 Credential=$accessKey/$scope, SignedHeaders=$signed, Signature=$sig"
        }

        fun encode(seg: String) = buildString {
            for (b in seg.toByteArray()) {
                val c = b.toInt().toChar()
                if (c.isLetterOrDigit() && c.code < 128 || c in "-_.~") append(c) else append("%%%02X".format(b))
            }
        }

        private fun hmac(key: ByteArray, data: String) =
            Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data.toByteArray()) }

        fun sha256Hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    }
}
