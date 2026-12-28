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

/** Manifeste cohérent (empreintes enchaînées), comme l'écrit l'app. */
private fun chained(session: String, vararg sha: String): JSONObject {
    var chain = ByteArray(32)
    return JSONObject().put("session", session).put("segments", JSONArray(sha.mapIndexed { i, h ->
        chain = MessageDigest.getInstance("SHA-256").digest(chain + ByteArray(32) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        JSONObject().put("file", "morceaux/seg_%06d.mp4".format(i + 1)).put("sha256", h).put("chain", chain.joinToString("") { "%02x".format(it) })
    }))
}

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
            // Manifeste réécrit : l'original reste, le nouveau est gardé à part.
            fun one(x: String) = chained("2026-12-21_10-00-00", x.repeat(64)).toString()
            assertEquals(201, call("PUT", "/Temoin/2026-12-21_10-00-00/manifest.json", one("a")))
            assertEquals(201, call("PUT", "/Temoin/2026-12-21_10-00-00/manifest.json", one("b")))
            assertEquals(one("a"), File(r.folder, "Temoin/2026-12-21_10-00-00/manifest.json").readText())
            assertTrue(File(r.folder, "Temoin/2026-12-21_10-00-00").list()!!.any { it.startsWith("manifest.json.autre-version-") })
            assertEquals(405, call("DELETE", "/Temoin/2026-12-21_10-00-00/seg_000001.mp4"))
            assertTrue(File(r.folder, "Temoin/2026-12-21_10-00-00/seg_000001.mp4").exists())
            // Chemins malveillants bruts (le client HTTP du test les normaliserait) : jamais hors du dossier.
            for (bad in listOf("/Temoin/../../evasion.txt", "/Temoin/%2e%2e/%2e%2e/evasion.txt", "/..%2f..%2fevasion.txt", "/%2e%2e%5c%2e%2e%5cevasion.txt"))
                assertTrue(bad, r.resolve(bad).let { it == null || it.canonicalPath.startsWith(r.folder.canonicalPath) })
            assertEquals(409, call("PUT", "/Temoin/2026-12-21_23-59-59/seg_000001.mp4", "x"))
            // Un téléphone volé ne peut déposer que des vidéos et leurs manifestes, dans « Temoin » seulement.
            val s = "/Temoin/2026-12-21_10-00-00"
            for (bad in listOf("/absent/seg_000001.mp4", "/Vid%C3%A9os/faux.mp4", "/intrus.mp4", "$s/programme.exe", "$s/page.html", "$s/.cache.mp4", "$s/raccourci.lnk",
                "$s/journal-reception.txt", "$s/a%5Cb.mp4", "$s/CON.mp4", "$s/x:y.mp4", "$s/morceaux/a/b.mp4", "/Temoin/seg_000001.mp4"))
                assertEquals(bad, 403, call("PUT", bad, "x"))
            assertEquals(403, call("MKCOL", "/Vid%C3%A9os/")); assertEquals(403, call("MKCOL", "$s/.cache/"))
            // … et n'apprend rien de ce qui est déjà ici : ni lecture, ni liste.
            assertEquals(405, call("GET", "$s/seg_000001.mp4")); assertEquals(403, call("PROPFIND", "$s/", "<x/>", depth = "1"))
            val list = http.newCall(Request.Builder().url("$base/Temoin/").header("Authorization", auth).header("Depth", "1").method("PROPFIND", null).build()).execute().use { it.header("X-Temoin-Assemble") to it.body!!.string() }
            assertEquals("1", list.first); assertFalse(list.second.contains("2026-12-21"))
            // Journal de l'ordinateur : une ligne par fichier, avec l'heure d'arrivée et l'empreinte.
            val journal = File(r.folder, "Temoin/2026-12-21_10-00-00/journal-reception.txt").readLines()
            assertTrue(journal.joinToString("\n"), journal.size == 4 && journal[0].contains("sha256=" + MessageDigest.getInstance("SHA-256").digest("video".toByteArray()).joinToString("") { "%02x".format(it) }))
            val wrong = client("00:11")
            assertTrue(runCatching { wrong.newCall(Request.Builder().url("$base/").head().build()).execute().close() }.isFailure)
        } finally { r.stop() }
    }

    /** Manifeste qui s'allonge pendant la prise : remplacé. Manifeste réécrit, ou prise déjà terminée : l'original reste en place. */
    @Test fun onlyAGrowingManifestReplacesTheOriginal() {
        val cfg = createTempDirectory().toFile(); val got = java.util.Collections.synchronizedList(ArrayList<String>())
        val r = Receiver(cfg, { got += it.name.replace(Regex("-2.*"), "") }) {}
        r.folder = File(cfg, "reception"); r.port = 19000 + (System.nanoTime() % 1000).toInt(); r.start()
        try {
            val http = client(r.fingerprint()); val auth = Credentials.basic(r.user, r.password); val s = "/Temoin/2026-12-21_11-00-00"
            fun call(m: String, path: String, body: String? = null) = http.newCall(Request.Builder().url("https://127.0.0.1:${r.port}$path").header("Authorization", auth)
                .method(m, body?.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code }
            fun manifest(vararg sha: String, end: Long = 0, complete: String? = null) = chained("2026-12-21_11-00-00", *sha.map { it.repeat(64) }.toTypedArray()).put("variant", "full")
                .also { j -> if (end > 0) j.put("finishedAtMs", end); complete?.let { j.put("complete", JSONArray().put(JSONObject().put("file", "a.mp4").put("sha256", it.repeat(64)))) } }.toString()
            fun here() = File(r.folder, "$s/manifest.json").readText()
            call("MKCOL", "/Temoin/"); call("MKCOL", "$s/")
            assertEquals(201, call("PUT", "$s/manifest.json", manifest("1"))); assertEquals(204, call("PUT", "$s/manifest.json", manifest("1", "2")))
            assertEquals(manifest("1", "2"), here())
            // Moins long, réponse perdue en route : rien de nouveau. Réécrit : gardé à part, l'original reste.
            assertEquals(204, call("PUT", "$s/manifest.json", manifest("1"))); assertEquals(201, call("PUT", "$s/manifest.json", manifest("1", "9", "3")))
            assertEquals(manifest("1", "2"), here())
            // Fin de la prise : ensuite, plus rien ne change, même un simple ajout.
            val final = manifest("1", "2", "3", end = 5, complete = "e"); assertEquals(204, call("PUT", "$s/manifest.json", final))
            for (forged in listOf(manifest("1", "2", "3", "4", end = 5, complete = "e"), manifest("1", "2", "3", end = 6, complete = "e"), manifest("1", "2", "3", end = 5, complete = "f")))
                assertEquals(201, call("PUT", "$s/manifest.json", forged))
            assertEquals(204, call("PUT", "$s/manifest.json", manifest("1", "2", "3", complete = "e")))
            assertEquals(final, here()); assertEquals(204, call("PUT", "$s/manifest.json", final)) // renvoi identique : sans effet
            assertEquals(3, got.count { it == "manifest.json" }); assertEquals(4, got.count { it == "manifest.json.autre-version" })
            assertTrue(File(r.folder, "$s/journal-reception.txt").readText().contains("(3 morceaux inscrits, fin de prise)"))
        } finally { r.stop() }
    }

    /** Téléphone qui perd le réseau en plein envoi, 30 fois de suite : le récepteur reste disponible et ne garde aucun fichier incomplet. */
    @Test fun abandonedUploadsDoNotBlockTheReceiver() {
        val cfg = createTempDirectory().toFile(); val r = Receiver(cfg) {}
        r.folder = File(cfg, "reception"); r.port = 17000 + (System.nanoTime() % 900).toInt(); r.start()
        val open = ArrayList<java.net.Socket>()
        try {
            val http = client(r.fingerprint()); val auth = Credentials.basic(r.user, r.password); val s = "/Temoin/2026-12-21_12-00-00"
            fun call(m: String, path: String, body: String? = null) = http.newCall(Request.Builder().url("https://127.0.0.1:${r.port}$path").header("Authorization", auth)
                .method(m, body?.toRequestBody("video/mp4".toMediaType())).build()).execute().use { it.code }
            call("MKCOL", "/Temoin/"); call("MKCOL", "$s/")
            val f = http.sslSocketFactory
            repeat(15) { i -> open += f.createSocket("127.0.0.1", r.port).apply { getOutputStream().write(("PUT $s/seg_%06d.mp4 HTTP/1.1\r\nHost: x\r\nAuthorization: $auth\r\nContent-Length: 100000\r\n\r\n".format(i + 1) + "z".repeat(40000)).toByteArray()); getOutputStream().flush() } }
            repeat(15) { open += java.net.Socket("127.0.0.1", r.port).apply { getOutputStream().write(byteArrayOf(0x16, 0x03, 0x01)); getOutputStream().flush() } } // coupé pendant la connexion sécurisée
            Thread.sleep(300)
            val t = System.nanoTime(); assertEquals(201, call("PUT", "$s/seg_000001.mp4", "video entière")); assertTrue((System.nanoTime() - t) / 1e9 < 2)
            assertEquals("video entière", File(r.folder, "$s/seg_000001.mp4").readText()); assertFalse(File(r.folder, "$s/seg_000002.mp4").exists())
        } finally { open.forEach { runCatching { it.close() } }; r.stop() }
    }

    /** Un appareil hostile ouvre des centaines de connexions : le téléphone, lui, entre toujours. Et le journal garde la vraie adresse de chacun. */
    @Test fun oneHostileDeviceCannotBlockTheOthers() {
        val cfg = createTempDirectory().toFile(); val logs = java.util.Collections.synchronizedList(ArrayList<String>()); val r = Receiver(cfg) { logs += it }
        r.folder = File(cfg, "reception"); r.port = 16000 + (System.nanoTime() % 900).toInt(); r.start()
        val hostile = ArrayList<java.net.Socket>()
        try {
            // Deux appareils d'essai sur la même machine : 127.0.0.2 (hostile) et 127.0.0.1 (téléphone).
            repeat(300) { runCatching { hostile += java.net.Socket().apply { bind(java.net.InetSocketAddress("127.0.0.2", 0)); connect(java.net.InetSocketAddress("127.0.0.1", r.port), 500); getOutputStream().write(byteArrayOf(0x16, 3, 1)) } } }
            Thread.sleep(300)
            val alive = hostile.count { h -> h.soTimeout = 1; try { h.getInputStream().read() >= 0 } catch (e: java.net.SocketTimeoutException) { true } catch (e: java.io.IOException) { false } }
            assertTrue("$alive connexions gardées", alive in 1..Gate.PER_DEVICE)
            val http = client(r.fingerprint()); val auth = Credentials.basic(r.user, r.password); val s = "/Temoin/2026-12-21_13-00-00"
            fun call(m: String, path: String, body: String? = null) = http.newCall(Request.Builder().url("https://127.0.0.1:${r.port}$path").header("Authorization", auth)
                .method(m, body?.toRequestBody("video/mp4".toMediaType())).build()).execute().use { it.code }
            val t = System.nanoTime(); call("MKCOL", "/Temoin/"); call("MKCOL", "$s/"); assertEquals(201, call("PUT", "$s/seg_000001.mp4", "vidéo")); assertTrue((System.nanoTime() - t) / 1e9 < 2)
            assertTrue(logs.joinToString("\n"), logs.any { "127.0.0.2 ouvre beaucoup trop de connexions" in it } && logs.none { "127.0.0.1 ouvre" in it })
            assertTrue(File(r.folder, "$s/journal-reception.txt").readText().contains("depuis 127.0.0.1"))
        } finally { hostile.forEach { runCatching { it.close() } }; r.stop() }
    }

    /** Refus en plein envoi d'un gros fichier : le téléphone lit bien la raison, au lieu d'une connexion cassée. */
    @Test fun refusalIsReadableEvenDuringALargeUpload() {
        val cfg = createTempDirectory().toFile(); val r = Receiver(cfg) {}
        r.folder = File(cfg, "reception"); r.port = 15000 + (System.nanoTime() % 900).toInt(); r.start()
        try {
            val http = client(r.fingerprint()); val body = ByteArray(6_000_000).toRequestBody("video/mp4".toMediaType())
            repeat(5) { assertEquals(403, http.newCall(Request.Builder().url("https://127.0.0.1:${r.port}/interdit.mp4").header("Authorization", Credentials.basic(r.user, r.password)).put(body).build()).execute().use { it.code }) }
            repeat(3) { assertEquals(401, http.newCall(Request.Builder().url("https://127.0.0.1:${r.port}/Temoin/a.mp4").put(body).build()).execute().use { it.code }) }
        } finally { r.stop() }
    }

    /** Réglages privés, et certificat abîmé remplacé au lieu d'empêcher le logiciel de démarrer. */
    @Test fun settingsArePrivateAndSurviveADamagedCertificate() {
        val cfg = File(createTempDirectory().toFile(), "reglages"); val logs = ArrayList<String>(); val a = Receiver(cfg) { logs += it }; val fp = a.fingerprint()
        if (java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix"))
            assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(cfg.toPath())))
        val b = Receiver(cfg) { logs += it }; assertEquals(a.password, b.password); assertEquals(fp, b.fingerprint()) // relu à l'identique
        File(cfg, "recepteur.p12").writeText("abîmé"); val c = Receiver(cfg) { logs += it }
        assertTrue(c.fingerprint() != fp); assertEquals(c.fingerprint(), Receiver(cfg) {}.fingerprint()); assertTrue(logs.any { "Scannez à nouveau" in it })
        assertEquals(setOf("recepteur.properties", "recepteur.p12", "recepteur-illisible.p12"), cfg.list()!!.toSet())
    }

    /** Le nom d'un appareil n'est jamais cherché sur le réseau (attente de 5 s et plus à chaque connexion) ; les noms ordinaires marchent toujours. */
    @Test fun deviceNamesAreNeverLookedUp() {
        val t = System.nanoTime()
        for (i in 1..20) assertEquals("192.0.2.$i", java.net.InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, i.toByte())).hostName)
        assertEquals("127.0.0.1", java.net.InetSocketAddress(java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 1).hostName) // sans le réglage : « localhost »
        assertTrue((System.nanoTime() - t) / 1e9 < 1); assertTrue(java.net.InetAddress.getByName("localhost").isLoopbackAddress)
    }

    @Test fun tailscaleStatusIsUnderstood() {
        val on = Tailscale.parse("""{"BackendState":"Running","Self":{"DNSName":"mon-pc.tail1.ts.net."},"Peer":{"a":{"OS":"android","DNSName":"pixel.tail1.ts.net.","Online":true},"b":{"OS":"linux","DNSName":"nas.tail1.ts.net."}}}""")!!
        assertEquals(Tailscale.State.CONNECTED, on.state); assertEquals("mon-pc.tail1.ts.net", on.name); assertEquals(listOf(Tailscale.Phone("pixel", true, null)), on.phones)
        // Liaison en cours : directe, ou par un relais (plus lente).
        fun link(extra: String) = Tailscale.parse("""{"BackendState":"Running","Peer":{"a":{"OS":"android","DNSName":"pixel.tail1.ts.net.","Online":true,"Relay":"par"$extra}}}""")!!.phones.single().direct
        assertEquals(true, link(""","Active":true,"CurAddr":"90.1.2.3:41641"""")); assertEquals(false, link(""","Active":true,"CurAddr":""""")); assertEquals(null, link(""","Active":false,"CurAddr":""""")) 
        assertEquals(Tailscale.State.DISCONNECTED, Tailscale.parse("""{"BackendState":"NeedsLogin"}""")!!.state)
        // Déconnexion automatique de Tailscale : la plus proche, ordinateur ou téléphone ; les autres appareils ne comptent pas.
        assertEquals(null, on.expiry)
        val dated = Tailscale.parse("""{"BackendState":"Running","Self":{"DNSName":"mon-pc.tail1.ts.net.","KeyExpiry":"2027-06-20T10:00:00Z"},"Peer":{
            "a":{"OS":"android","DNSName":"pixel.tail1.ts.net.","KeyExpiry":"2027-05-01T08:30:00Z"},"b":{"OS":"linux","DNSName":"serveur.tail1.ts.net.","KeyExpiry":"2027-01-01T00:00:00Z"}}}""")!!
        assertEquals(java.time.Instant.parse("2027-05-01T08:30:00Z"), dated.expiry)
    }

    @Test fun qrCodeContentIsAcceptedByThePhone() {
        val r = Receiver(createTempDirectory().toFile()) {}
        if (r.addresses().isEmpty()) return // machine sans réseau : l'écran l'indique au lieu d'afficher un QR code inutile
        val c = org.temoin.PairingCode.parse(r.pairingCode())!!
        assertEquals(r.user, c.user); assertEquals(r.password, c.password); assertEquals(r.fingerprint(), c.fingerprint)
        assertTrue(c.urls.isNotEmpty() && c.urls.size <= 5)
    }

    /** Le nom Tailscale de l'ordinateur n'est donné au téléphone que sans adresse 100.x : le chercher le révélerait au Wi-Fi. */
    @Test fun theTailscaleNameIsOnlyALastResort() {
        val l = Receiver(createTempDirectory().toFile()) {}.addresses("mon-pc.tail1.ts.net").map { it.url }
        assertEquals(l.none { "//100." in it && Receiver.isTailscale(java.net.InetAddress.getByName(java.net.URI(it).host)) }, l.any { "ts.net" in it })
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

    /** Autorité d'horodatage d'essai : signature valable, mais autorité inconnue de l'ordinateur. */
    private fun stamp(manifest: File): ByteArray {
        val kp = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair(); val now = System.currentTimeMillis()
        val name = org.bouncycastle.asn1.x500.X500Name("CN=Horodatage d'essai"); val one = java.math.BigInteger.ONE
        val cert = org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder(name, one, java.util.Date(now - 3_600_000), java.util.Date(now + 3_600_000), name, kp.public)
            .addExtension(org.bouncycastle.asn1.x509.Extension.extendedKeyUsage, true, org.bouncycastle.asn1.x509.ExtendedKeyUsage(org.bouncycastle.asn1.x509.KeyPurposeId.id_kp_timeStamping))
            .build(org.bouncycastle.operator.jcajce.JcaContentSignerBuilder("SHA256withECDSA").build(kp.private))
        val sha256 = org.bouncycastle.asn1.x509.AlgorithmIdentifier(org.bouncycastle.tsp.TSPAlgorithms.SHA256)
        val gen = org.bouncycastle.tsp.TimeStampTokenGenerator(
            org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder().build("SHA256withECDSA", kp.private, org.bouncycastle.cert.jcajce.JcaX509CertificateConverter().getCertificate(cert)),
            org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder().build().get(sha256), org.bouncycastle.asn1.ASN1ObjectIdentifier("1.2.3.4"))
        gen.addCertificates(org.bouncycastle.cert.jcajce.JcaCertStore(listOf(cert)))
        val req = org.bouncycastle.tsp.TimeStampRequestGenerator().apply { setCertReq(true) }.generate(org.bouncycastle.tsp.TSPAlgorithms.SHA256, sha(manifest.readBytes()))
        return org.bouncycastle.tsp.TimeStampResponseGenerator(gen, org.bouncycastle.tsp.TSPAlgorithms.ALLOWED).generate(req, one, java.util.Date()).encoded
    }

    @Test fun aGenuineTimestampCountsEvenIfAForgeryArrivedFirst() {
        val id = Age.generate(); val s = session(id); val m = File(s, "manifest.json"); val v = Verifier(id)
        assertEquals(null, v.checkTimestamp(m).ok)                                        // aucun horodatage : ce n'est pas une anomalie
        File(s, "manifest.tsr").writeText("faux"); assertEquals(false, v.checkTimestamp(m).ok)
        File(s, "manifest.tsr${Receiver.OTHER}20261221-100000-000").writeBytes(stamp(m)) // le vrai, arrivé ensuite, est rangé à côté
        assertTrue(v.checkTimestamp(m).detail, "autorité inconnue" in v.checkTimestamp(m).detail)
        v.verify(s).let { assertFalse(it.stamped); assertTrue(it.dubious); assertTrue("cette date n'est PAS prouvée ici" in Verifier.html(it)) } // n'importe qui peut fabriquer un tel horodatage
        m.appendText(" "); assertEquals(false, v.checkTimestamp(m).ok)                   // vrai horodatage, mais d'un autre manifeste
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

    // ------------------------------------------------------------------ deuxième relecture de sécurité

    /** Rouvert par son raccourci, un second Témoin croyait changer le mot de passe d'un téléphone volé : le premier, qui reçoit, gardait l'ancien. */
    @Test fun onlyOneRunsAtATime() {
        val cfg = createTempDirectory().toFile(); val first = OnlyOne(cfg); assertTrue(first.first()); val second = OnlyOne(cfg); assertFalse(second.first())
        assertFalse("le premier ne répond pas", second.callFirst(300)); assertFalse(first.called())
        val shown = java.util.concurrent.CompletableFuture.supplyAsync { (1..50).any { Thread.sleep(50); first.called() } }
        assertTrue(second.callFirst()); assertTrue(shown.get()); first.release(); assertTrue("la place est libre", second.first()); second.release()
    }

    /** Sous Windows, « /Applications/… » désigne la racine du disque, où un autre compte peut déposer un programme. */
    @Test fun tailscaleIsOnlyStartedFromItsOwnPlace() {
        assertEquals(listOf(listOf("C:\\Program Files\\Tailscale\\tailscale.exe")), Tailscale.commands(windows = true, mac = false))
        assertEquals(listOf(listOf("tailscale")), Tailscale.commands(windows = false, mac = false))
    }

    /** Un horodatage fabriqué, envoyé après coup, ne jette pas de doute sur la date d'une vraie prise, et le rapport ne dit pas le nom du compte. */
    @Test fun anUnknownAuthorityCastsNoDoubt() {
        val id = Age.generate(); val s = session(id); val m = File(s, "manifest.json")
        m.writeText(org.json.JSONObject(m.readText()).put("finishedAtMs", System.currentTimeMillis() - 400L * 86_400_000).toString()); File(s, "manifest.tsr").writeBytes(stamp(m))
        val html = Verifier.html(Verifier(id).verify(s)); assertTrue("autorité inconnue" in html); assertFalse("la date de la prise n'est donc pas prouvée" in html.replace("&#39;", "'"))
        assertFalse(System.getProperty("user.home") + "/.temoin" in html)
    }

    /** Corbeille désactivée, trop petite ou réglages illisibles : Windows effacerait pour de bon, sans le dire. */
    @Test fun aBinThatWouldEraseIsNotTrusted() {
        val go = 1L shl 30; fun reg(nuke: Int, max: Int) = "HKEY_CURRENT_USER\\...\\Volume\\{1b2c}\r\n    MaxCapacity    REG_DWORD    0x${max.toString(16)}\r\n    NukeOnDelete    REG_DWORD    0x$nuke\r\n"
        assertEquals(0, Trash.limit(reg(0, 9000) + reg(1, 9000), 500 * go)); assertEquals(500 * (1L shl 20), Trash.limit(reg(0, 9000) + reg(0, 1000), 500 * go))
        assertEquals("ERREUR : clé absente", 27 * go / 2, Trash.limit("ERREUR", 500 * go)); assertEquals(0, Trash.limit("    NoRecycleFiles    REG_DWORD    0x1", 500 * go))
    }

    /** Sans corbeille sûre : un dossier ordinaire du même disque. Rien n'est effacé, et deux du même nom ne se remplacent pas. */
    @Test fun withoutABinNothingIsErased() {
        val box = createTempDirectory().toFile(); val t = Trash({ box }) { null }
        for (i in 1..2) { val f = File(box, "Videos/a.mp4").apply { parentFile.mkdirs(); writeText("$i") }; if (System.getProperty("os.name") == "Linux") assertFalse(t.binKeeps(listOf(f))); assertTrue(t.take(f, bin = false)); assertFalse(f.exists()) }
        assertEquals(listOf("1", "2"), listOf("a.mp4", "a (2).mp4").map { File(box, "Supprimees/$it").readText() }); assertFalse("déjà partie", t.take(File(box, "Videos/a.mp4"), bin = false))
    }

    /** Fichier tenu un instant par un antivirus : rien n'est « anormal », et le rapport, fait pour être donné, ne cite pas le dossier personnel. */
    @Test fun aFileHeldOpenIsNotAnAnomaly() {
        val id = Age.generate(); val s = session(id); assertTrue(Verifier(id).verify(s).ok)
        val report = Verifier(id).apply { opening = { if ("000002" in it.name) throw java.io.FileNotFoundException("${it.path} (Permission denied)") } }.verify(s)
        assertEquals(Verifier.Verdict.PARTIAL, report.verdict); val html = Verifier.html(report); assertTrue(html, "ouvert dans un autre logiciel" in html); assertFalse(html, s.parentFile.path in html)
    }
}
