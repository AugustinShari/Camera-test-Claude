package org.temoin.desktop

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.temoin.Age
import java.io.File
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.io.path.createTempDirectory

class ReceiverTest {
    /** Client qui n'accepte QUE le certificat dont l'empreinte est attendue (comme le téléphone). */
    private fun client(fp: String): OkHttpClient {
        fun fpOf(c: X509Certificate) = MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString(":") { "%02X".format(it) }
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = throw UnsupportedOperationException()
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) { if (fpOf(c[0]) != fp) throw java.security.cert.CertificateException("empreinte") }
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
        return OkHttpClient.Builder().sslSocketFactory(ctx.socketFactory, tm).hostnameVerifier { _, _ -> true }.build()
    }

    @Test fun phoneLikeUploadWorksAndDeleteIsRefused() {
        val cfg = createTempDirectory().toFile()
        val r = Receiver(cfg) {}
        r.folder = File(cfg, "reception"); r.port = 18000 + (System.nanoTime() % 1000).toInt()
        r.start()
        try {
            val base = "https://127.0.0.1:${r.port}"
            val http = client(r.fingerprint())
            val auth = Credentials.basic(r.user, r.password)
            fun call(m: String, path: String, body: String? = null, a: String? = auth, depth: String? = null) =
                http.newCall(Request.Builder().url(base + path).apply { a?.let { header("Authorization", it) }; depth?.let { header("Depth", it) } }
                    .method(m, body?.toRequestBody("application/octet-stream".toMediaType())).build()).execute().use { it.code }
            assertEquals(401, call("PROPFIND", "/", a = null))
            assertEquals(401, call("PROPFIND", "/", a = Credentials.basic("temoin", "faux")))
            assertEquals(207, call("PROPFIND", "/", "<x/>", depth = "0"))
            assertEquals(201, call("MKCOL", "/Temoin/"))
            assertEquals(405, call("MKCOL", "/Temoin/"))
            assertEquals(201, call("MKCOL", "/Temoin/2026-12-21_10-00-00/"))
            assertEquals(201, call("PUT", "/Temoin/2026-12-21_10-00-00/seg_000001.mp4", "video"))
            assertEquals(204, call("PUT", "/Temoin/2026-12-21_10-00-00/seg_000001.mp4", "video"))
            assertEquals("video", File(r.folder, "Temoin/2026-12-21_10-00-00/seg_000001.mp4").readText())
            // Contenu différent sous le même nom : l'original reste intact, le nouveau est gardé à part.
            assertEquals(201, call("PUT", "/Temoin/2026-12-21_10-00-00/seg_000001.mp4", "remplacement"))
            assertEquals("video", File(r.folder, "Temoin/2026-12-21_10-00-00/seg_000001.mp4").readText())
            assertTrue(File(r.folder, "Temoin/2026-12-21_10-00-00").list()!!.any { it.startsWith("seg_000001.mp4.autre-version-") })
            // Manifeste mis à jour : remplacé, l'ancienne version est conservée.
            assertEquals(201, call("PUT", "/Temoin/2026-12-21_10-00-00/manifest.json", "v1"))
            assertEquals(204, call("PUT", "/Temoin/2026-12-21_10-00-00/manifest.json", "v2"))
            assertEquals("v2", File(r.folder, "Temoin/2026-12-21_10-00-00/manifest.json").readText())
            assertTrue(File(r.folder, "Temoin/2026-12-21_10-00-00").list()!!.any { it.startsWith(".versions-manifest.json.") })
            assertEquals(405, call("DELETE", "/Temoin/2026-12-21_10-00-00/seg_000001.mp4"))
            assertTrue(File(r.folder, "Temoin/2026-12-21_10-00-00/seg_000001.mp4").exists())
            // Chemins malveillants bruts (le client HTTP du test les normaliserait) : jamais hors du dossier.
            for (bad in listOf("/Temoin/../../evasion.txt", "/Temoin/%2e%2e/%2e%2e/evasion.txt", "/..%2f..%2fevasion.txt", "/%2e%2e%5c%2e%2e%5cevasion.txt"))
                assertTrue(bad, r.resolve(bad).let { it == null || it.canonicalPath.startsWith(r.folder.canonicalPath) })
            assertEquals(409, call("PUT", "/absent/fichier.mp4", "x"))
            val wrong = client("00:11")
            assertTrue(runCatching { wrong.newCall(Request.Builder().url("$base/").head().build()).execute().close() }.isFailure)
        } finally { r.stop() }
    }

    @Test fun qrCodeContentIsAcceptedByThePhone() {
        val r = Receiver(createTempDirectory().toFile()) {}
        if (r.addresses().isEmpty()) return // machine sans réseau : l'écran l'indique au lieu d'afficher un QR code inutile
        val c = org.temoin.PairingCode.parse(r.pairingCode())!!
        assertEquals(r.user, c.user); assertEquals(r.password, c.password); assertEquals(r.fingerprint(), c.fingerprint)
        assertTrue(c.urls.isNotEmpty() && c.urls.size <= 5)
    }

    @Test fun tailscaleRangeRecognised() {
        assertTrue(Receiver.isTailscale(java.net.InetAddress.getByName("100.100.1.2")))
        assertFalse(Receiver.isTailscale(java.net.InetAddress.getByName("100.200.1.2")))
        assertFalse(Receiver.isTailscale(java.net.InetAddress.getByName("192.168.1.10")))
    }

    @Test fun certificateIsStableAcrossRestarts() {
        val cfg = createTempDirectory().toFile()
        assertEquals(Receiver(cfg) {}.fingerprint(), Receiver(cfg) {}.fingerprint())
    }
}

class VerifierTest {
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Prise fabriquée comme le fait l'app : morceaux chiffrés + manifeste chaîné + fichier complet chiffré. */
    private fun session(id: Age.Identity): File {
        val s = createTempDirectory().toFile().resolve("2026-12-21_10-00-00").apply { mkdirs() }
        File(s, "morceaux").mkdirs()
        val segs = JSONArray(); var chain = ByteArray(32)
        val parts = (1..3).map { "morceau $it".repeat(5000).toByteArray() }
        parts.forEachIndexed { i, data ->
            val name = "morceaux/seg_%06d.mp4".format(i + 1)
            val plain = File(s, name).apply { writeBytes(data) }
            Age.encryptFile(plain, File(s, "$name.age"), listOf(id.publicKey)); plain.delete()
            val h = sha(data); chain = MessageDigest.getInstance("SHA-256").run { update(chain); update(h); digest() }
            segs.put(JSONObject().put("file", name).put("sha256", hex(h)).put("chain", hex(chain)).put("durationMs", 5000))
        }
        val whole = parts.reduce { a, b -> a + b }
        File(s, "w").writeBytes(whole); Age.encryptFile(File(s, "w"), File(s, "2026-12-21_10-00-00.mp4.age"), listOf(id.publicKey)); File(s, "w").delete()
        val complete = JSONArray().put(JSONObject().put("file", "2026-12-21_10-00-00.mp4").put("sha256", hex(sha(whole))).put("durationMs", 15000))
        File(s, "manifest.json").writeText(JSONObject().put("variant", "full").put("segments", segs).put("complete", complete).toString(2))
        return s
    }

    @Test fun intactSessionVerifiesAndDecrypts() {
        val id = Age.generate()
        val s = session(id)
        val r = Verifier(id).verify(s, File(s, "dechiffre"))
        assertTrue(r.lines.joinToString { "${it.ok} ${it.what} ${it.detail}" }, r.ok)
        assertTrue(File(s, "dechiffre/2026-12-21_10-00-00.mp4").readText().startsWith("morceau 1"))
        assertTrue(Verifier.html(r).contains("aucune modification"))
    }

    @Test fun tamperedFileOrManifestIsDetected() {
        val id = Age.generate()
        val s = session(id)
        // Fichier remplacé (chiffré correctement mais contenu différent)
        val f = File(s, "morceaux/seg_000002.mp4"); f.writeText("autre contenu")
        Age.encryptFile(f, File(s, "morceaux/seg_000002.mp4.age"), listOf(id.publicKey)); f.delete()
        assertFalse(Verifier(id).verify(s).ok)
        // Manifeste retouché : la chaîne casse
        val s2 = session(id)
        val m = File(s2, "manifest.json"); m.writeText(m.readText().replaceFirst("\"durationMs\": 5000", "\"durationMs\": 4000").replaceFirst(Regex("\"sha256\": \"[0-9a-f]{4}"), "\"sha256\": \"0000"))
        assertFalse(Verifier(id).verify(s2).ok)
    }

    @Test fun nothingVerifiableIsNotReportedAsIntact() {
        val id = Age.generate()
        val s = session(id)
        s.walkTopDown().filter { it.name.endsWith(".age") }.forEach { it.delete() } // vidéos absentes du dossier
        val r = Verifier(id).verify(s)
        assertFalse(r.lines.joinToString { "${it.ok} ${it.detail}" }, r.ok)
    }

    @Test fun manifestPointingOutsideSessionIsRejected() {
        val id = Age.generate()
        val s = session(id)
        File(s.parentFile, "secret.mp4").writeText("hors de la prise")
        val m = File(s, "manifest.json")
        m.writeText(m.readText().replace("2026-12-21_10-00-00.mp4\"", "../secret.mp4\""))
        val r = Verifier(id).verify(s, File(createTempDirectory().toFile(), "out"))
        assertFalse(r.lines.any { it.what.contains("secret") && it.ok == true })
    }

    @Test fun withoutKeyEncryptedFilesAreReportedNotPassed() {
        val s = session(Age.generate())
        assertFalse(Verifier(null).verify(s).ok)
    }
}
