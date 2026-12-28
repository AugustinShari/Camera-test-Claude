package org.temoin.desktop

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.temoin.Age
import org.temoin.Mp4Join
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.io.path.createTempDirectory

/** Téléphone saisi, qui connaît le mot de passe : vrai récepteur HTTPS, vrai journal, vrai assembleur, et des envois faits pour tromper ou bloquer. */
class SeizedPhoneTest {
    companion object {
        private const val N = 6
        private lateinit var media: File
        private fun sh(vararg c: String): String { val p = ProcessBuilder(*c).redirectErrorStream(true).start(); val o = p.inputStream.bufferedReader().readText(); check(p.waitFor() == 0) { o }; return o }
        /** Image (contenu décodé) → « vrai3 », « faux2 »… : dit exactement d'où vient chaque image d'une vidéo assemblée. */
        private val origin = HashMap<String, String>()
        @BeforeClass @JvmStatic fun prepare() {
            assumeTrue("ffmpeg absent", runCatching { sh("ffmpeg", "-version") }.isSuccess)
            media = createTempDirectory("temoin-media").toFile()
            for ((name, size, src) in listOf(Triple("vrai", "320x180", "testsrc2"), Triple("leger", "160x90", "testsrc2"), Triple("faux", "320x180", "mandelbrot"))) {
                File(media, name).mkdirs()
                sh("ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "$src=size=$size:rate=30", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-t", "$N",
                    "-c:v", "libx264", "-preset", "ultrafast", "-g", "30", "-keyint_min", "30", "-sc_threshold", "0", "-bf", "0", "-pix_fmt", "yuv420p", "-c:a", "aac",
                    "-f", "segment", "-segment_time", "1", "-segment_time_delta", "0.02", "-reset_timestamps", "1", "-segment_start_number", "1", File(media, "$name/seg_%06d.mp4").path)
                for (i in 1..N) images(File(media, "$name/seg_%06d.mp4".format(i))).forEach { origin.putIfAbsent(it, "$name$i") }
            }
        }
        private fun images(f: File) = sh("ffmpeg", "-loglevel", "error", "-i", f.path, "-map", "0:v:0", "-f", "framemd5", "-").lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.substringAfterLast(',').trim() }
        private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }

    private val s = "2026-12-21_10-00-00"
    private lateinit var cfg: File; private lateinit var r: Receiver; private lateinit var asm: Assembler; private lateinit var http: OkHttpClient; private lateinit var auth: String
    private var ahead = 0L; private val logs = java.util.Collections.synchronizedList(ArrayList<String>())
    private val dir get() = File(r.folder, "Temoin/$s")

    @Before fun up() {
        cfg = createTempDirectory("temoin").toFile(); r = Receiver(File(cfg, "reglages")) { logs += it }; r.folder = File(cfg, "reception"); r.port = 20000 + (System.nanoTime() % 5000).toInt(); r.checkEveryMs = 200; r.start()
        val fp = r.fingerprint()
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = throw UnsupportedOperationException(); override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) { if (sha(c[0].encoded).joinToString(":") { "%02X".format(it) } != fp) throw java.security.cert.CertificateException("empreinte") }
        }
        http = OkHttpClient.Builder().sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }.socketFactory, tm).hostnameVerifier { _, _ -> true }.proxy(java.net.Proxy.NO_PROXY).build()
        auth = Credentials.basic(r.user, r.password); asm = Assembler({ r.folder }, { logs += it }, clock = { System.currentTimeMillis() + ahead })
        for (d in listOf("", "/$s", "/$s/morceaux", "/$s/version-legere")) assertEquals(201, call("MKCOL", "/Temoin$d/"))
    }
    @After fun down() { r.stop(); cfg.deleteRecursively() }

    private fun call(m: String, path: String, body: ByteArray? = null) = http.newCall(Request.Builder().url("https://127.0.0.1:${r.port}$path").header("Authorization", auth).method(m, body?.toRequestBody("application/octet-stream".toMediaType())).build()).execute().use { it.code }
    private fun seg(kind: String, i: Int) = File(media, "$kind/seg_%06d.mp4".format(i)).readBytes()
    private fun name(i: Int) = "seg_%06d.mp4".format(i)
    private fun enc(b: ByteArray, k: Age.Identity) = ByteArrayOutputStream().also { Age.encrypt(b.inputStream(), it, listOf(k.publicKey)) }.toByteArray()
    private fun send(kind: String, r: IntRange, sub: String = if (kind == "leger") "version-legere" else "morceaux") = r.forEach { assertEquals(201, call("PUT", "/Temoin/$s/$sub/${name(it)}", seg(kind, it))) }
    /** Manifeste comme l'écrit l'app ; [at] : position de chaque morceau, en microsecondes. */
    private fun manifest(files: List<Pair<String, ByteArray>>, variant: String = "full", end: Boolean = false, at: (Int) -> Long = { it * 1_000_000L }): JSONObject {
        var chain = ByteArray(32); val a = JSONArray()
        files.forEachIndexed { i, (n, b) -> val h = sha(b); chain = sha(chain + h); a.put(JSONObject().put("file", n).put("bytes", b.size).put("startUs", at(i)).put("durationMs", 967).put("sha256", hex(h)).put("chain", hex(chain)).put("closedAtMs", 1_000L * i)) }
        return JSONObject().put("session", s).put("variant", variant).put("segments", a).also { if (end) it.put("finishedAtMs", 5L) }
    }
    private fun hd(r: IntRange, kind: String = "vrai") = r.map { "morceaux/${name(it)}" to seg(kind, it) }
    private fun put(j: JSONObject, path: String = "manifest.json") = call("PUT", "/Temoin/$s/$path", j.toString().toByteArray())
    /** Un moment plus tard, les envois calmés. */
    private fun look(): Assembler.Recording { ahead += 200_000; return asm.process(s)!! }
    private val videos get() = File(r.folder, "Videos").list().orEmpty().filter { it.endsWith(".mp4") }.sorted()
    private fun from(f: File) = images(f).map { origin[it] ?: "?" }.fold(ArrayList<String>()) { a, n -> if (a.lastOrNull() != n) a += n; a }
    private fun genuine(r: IntRange) = r.map { "vrai$it" }

    // ------------------------------------------------------------------ tromper

    @Test fun nearlyIdenticalNamesAreRefusedAndIgnored() {
        send("vrai", 1..5); put(manifest(hd(1..3)))
        for (bad in listOf("morceaux/seg_4.mp4", "morceaux/seg_0000004.mp4", "morceaux/seg_000004 (2).mp4", "morceaux/seg_000004.mp4.mp4", "version-legere/video.mp4", "autres/seg_000004.mp4", "morceaux/manifest-avant.json"))
            assertEquals(bad, 403, call("PUT", "/Temoin/$s/" + bad.replace(" ", "%20"), seg("faux", 4)))
        assertEquals(403, call("MKCOL", "/Temoin/$s/autres/"))
        File(dir, "morceaux/seg_4.mp4").writeBytes(seg("faux", 4)) // même déposé autrement, il ne compte pas
        val x = look(); assertEquals(genuine(1..5), from(x.videos.single()))
    }

    /** Prise chiffrée : un faux morceau en clair, du même numéro, arrive après l'original, puis un manifeste l'annonce. */
    @Test fun plainForgeryDoesNotReplaceTheEncryptedOriginal() {
        val id = Age.generate(); asm.identities = listOf(id)
        for (i in 1..5) assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(i)}.age", enc(seg("vrai", i), id)))
        put(manifest(hd(1..3))); send("faux", 4..5)
        assertEquals(204, put(manifest(hd(1..3) + hd(4..5, "faux"), end = true)))
        val x = look(); assertEquals(genuine(1..5), from(x.videos.single())); assertEquals(Assembler.State.PARTIAL, x.state); assertTrue(x.detail, "2 morceau(x) contredit(s)" in x.detail)
        // Le rapport contrôle les mêmes morceaux que la vidéo : les originaux, que le faux manifeste contredit.
        val report = Verifier(id).verify(dir); assertFalse(report.ok); assertEquals(2, report.lines.count { it.ok == false && "empreinte différente" in it.detail }); assertTrue(report.lines.any { "2 fichier(s) présent(s) à la fois" in it.detail })
        assertTrue(Verifier(emptyList()).verify(dir).sealed)
    }

    /** Un manifeste prolongé qui change la position, la durée ou la date d'un morceau déjà inscrit est rangé à part. */
    @Test fun nothingAlreadyWrittenInTheManifestCanChange() {
        send("vrai", 1..5); assertEquals(201, put(manifest(hd(1..5)))); val first = File(dir, "manifest.json").readText()
        assertEquals(201, put(manifest(hd(1..5), end = true) { (4 - it) * 1_000_000L }))
        for ((key, v) in listOf("durationMs" to 1, "closedAtMs" to 9_999_999, "bytes" to 1)) assertEquals(201, put(manifest(hd(1..5), end = true).also { it.getJSONArray("segments").getJSONObject(2).put(key, v) }))
        assertEquals(first, File(dir, "manifest.json").readText()); assertEquals(genuine(1..5), from(look().videos.single()))
        assertEquals(204, put(manifest(hd(1..5), end = true).put("interrupted", true))) // terminé au lancement suivant de l'app : une vraie suite
        val x = look(); assertEquals(Assembler.State.COMPLETE, x.state)
        val report = Verifier(null).verify(dir); assertTrue(report.lines.any { it.ok == null && "arrêté en pleine prise" in it.detail }); assertTrue(report.lines.any { "4 fichier(s) reçu(s) ensuite avec un contenu différent" in it.detail })
    }

    /** Faux morceaux ajoutés à une prise encore ouverte, avec une position au début : ils restent après les vrais. */
    @Test fun forgedPiecesCannotSlipIntoTheMiddle() {
        send("vrai", 1..3); put(manifest(hd(1..3))); send("faux", 4..5)
        assertEquals(204, put(manifest(hd(1..3) + hd(4..5, "faux")) { if (it < 3) it * 1_000_000L else 500_000L }))
        assertEquals(genuine(1..3) + listOf("faux4", "faux5"), from(look().videos.single()))
    }

    /** Fin de la haute qualité annoncée trop tôt : la suite, arrivée en version légère, reste dans la vidéo. */
    @Test fun earlyEndOfHdKeepsTheLightContinuation() {
        send("leger", 1..6); put(manifest((1..6).map { name(it) to seg("leger", it) }, "light"), "version-legere/manifest.json")
        send("vrai", 1..3); put(manifest(hd(1..3))); assertEquals(204, put(manifest(hd(1..3), end = true)))
        val x = look(); assertEquals(Assembler.State.PARTIAL, x.state); assertTrue(x.detail, "ne montre pas toute la prise" in x.detail); assertEquals(5.8, x.durationMs / 1000.0, 0.3)
        assertEquals((1..6).map { "leger$it" }, from(x.videos[0])); assertEquals(genuine(1..3), from(x.videos[1])); assertEquals(2, x.videos.size)
    }

    /** Prise terminée et complète : une caméra avant ou une version légère « retrouvée » le lendemain n'est pas mêlée à la vraie vidéo. */
    @Test fun tracksAddedAfterTheEndAreSetAside() {
        send("vrai", 1..5); put(manifest(hd(1..5), end = true)); assertEquals(Assembler.State.COMPLETE, look().state); val before = hex(sha(File(r.folder, "Videos/$s.mp4").readBytes()))
        call("MKCOL", "/Temoin/$s/morceaux-avant/"); send("faux", 1..5, "morceaux-avant")
        put(manifest((1..5).map { "morceaux-avant/${name(it)}" to seg("faux", it) }, "avant", end = true), "manifest-avant.json")
        for (i in 1..6) call("PUT", "/Temoin/$s/version-legere/${name(i)}", seg("faux", i)); put(manifest((1..6).map { name(it) to seg("faux", it) }, "light", end = true), "version-legere/manifest.json")
        val x = look(); assertEquals(Assembler.State.COMPLETE, x.state); assertTrue(x.detail, "morceaux inconnus" in x.detail)
        assertEquals(listOf("$s - camera avant, suite non verifiee.mp4", "$s - suite non verifiee.mp4", "$s.mp4"), videos); assertEquals(before, hex(sha(File(r.folder, "Videos/$s.mp4").readBytes())))
        // Le rapport le dit, sans rendre la vraie prise suspecte : sinon, il suffirait d'un ajout pour discréditer n'importe quelle preuve.
        val report = Verifier(null).verify(dir); assertTrue(report.lines.joinToString(), report.ok); assertEquals(2, report.lines.count { it.ok == null && "arrivé après la fin de la prise" in it.detail })
    }

    /** L'inverse : une vraie caméra avant, envoyée en dernier après une coupure. Le téléphone l'avait annoncée dès le premier morceau, elle compte. */
    @Test fun anAnnouncedFrontCameraCountsWheneverItArrives() {
        fun all(vararg t: String) = manifest(hd(1..5), end = true).put("tracks", JSONArray(t.toList()))
        send("vrai", 1..5); put(all("avant")); call("MKCOL", "/Temoin/$s/morceaux-avant/"); send("faux", 1..5, "morceaux-avant")
        put(manifest((1..5).map { "morceaux-avant/${name(it)}" to seg("faux", it) }, "avant", end = true), "manifest-avant.json")
        assertEquals(Assembler.State.COMPLETE, look().state); assertEquals(listOf("$s - camera avant.mp4", "$s.mp4"), videos)
        val report = Verifier(null).verify(dir); assertTrue(report.lines.joinToString("\n"), report.ok); assertTrue(report.lines.any { it.ok == true && "caméra avant" in it.what })
    }

    /** Prise à une seule caméra : personne ne peut en annoncer une seconde en cours de route. */
    @Test fun aFrontCameraCannotBeAnnouncedLater() {
        send("vrai", 1..3); put(manifest(hd(1..3)).put("tracks", JSONArray())); send("vrai", 4..5)
        assertEquals(201, put(manifest(hd(1..5)).put("tracks", JSONArray(listOf("avant"))))) // mis à part
        call("MKCOL", "/Temoin/$s/morceaux-avant/"); send("faux", 1..5, "morceaux-avant"); put(manifest((1..5).map { "morceaux-avant/${name(it)}" to seg("faux", it) }, "avant", end = true), "manifest-avant.json")
        assertEquals(204, put(manifest(hd(1..5), end = true).put("tracks", JSONArray())))
        assertEquals(Assembler.State.COMPLETE, look().state); assertEquals(listOf("$s - camera avant, suite non verifiee.mp4", "$s.mp4"), videos); assertTrue(Verifier(null).verify(dir).ok)
    }

    /** Coupure de courant : la dernière ligne du journal manque. Une vraie prise ne doit pas passer pour modifiée, une retouche doit rester visible. */
    @Test fun aLostJournalLineIsNotAnAnomaly() {
        val log = File(dir, Receiver.JOURNAL); fun lose(n: Int = 1) = log.writeText(log.readLines().dropLast(n).joinToString("") { it + "\n" })
        send("vrai", 1..3); put(manifest(hd(1..3))); send("vrai", 4..5); val last = manifest(hd(1..5), end = true); put(last); assertTrue(Verifier(null).verify(dir).ok)
        lose(); val r1 = Verifier(null).verify(dir); assertEquals(r1.lines.joinToString("\n"), Verifier.Verdict.PARTIAL, r1.verdict); assertTrue(r1.lines.any { "coupure de courant" in it.detail })
        lose(2); val r3 = Verifier(null).verify(dir); assertEquals(r3.lines.joinToString("\n"), Verifier.Verdict.PARTIAL, r3.verdict); assertTrue(r3.reasons.joinToString(), r3.reasons.any { "et de 2 morceau(x)" in it })
        assertEquals(204, put(last)); assertTrue("remise au renvoi du téléphone", Verifier(null).verify(dir).ok); val n = log.readLines().size; put(last); assertEquals(n, log.readLines().size)
        // Raccourci à la main, ou prolongé d'un morceau changé ici : anomalie.
        val m = File(dir, "manifest.json"); m.writeText(manifest(hd(1..4), end = true).toString()); assertEquals(Verifier.Verdict.ANOMALY, Verifier(null).verify(dir).verdict)
        lose(); m.writeText(last.toString()); for (i in 4..5) assertEquals(204, call("PUT", "/Temoin/$s/morceaux/${name(i)}", seg("vrai", i))) // lignes remises
        File(dir, "morceaux/${name(5)}").writeBytes(seg("faux", 5)); m.writeText(manifest(hd(1..4) + hd(5..5, "faux"), end = true).toString())
        assertEquals(Verifier.Verdict.ANOMALY, Verifier(null).verify(dir).verdict)
    }

    /** Rapport demandé pendant que le téléphone envoie encore : un manifeste qui s'allonge entre-temps n'est pas une retouche. */
    @Test fun aReportMadeWhileReceivingIsNotAnAnomaly() {
        fun light(r: IntRange) = manifest(r.map { name(it) to seg("leger", it) }, "light")
        send("leger", 1..3); put(light(1..3), "version-legere/manifest.json"); send("vrai", 1..3); put(manifest(hd(1..3)))
        var once = false
        val report = Verifier(null).verify(dir) { if (!once) { once = true; send("leger", 4..6); assertEquals(204, put(light(1..6), "version-legere/manifest.json")) } }
        assertEquals(report.lines.joinToString("\n"), Verifier.Verdict.PARTIAL, report.verdict); assertTrue(report.lines.none { it.ok == false })
    }

    /** Journal bloqué par un autre programme (Windows) : la vidéo est reçue quand même, et rien ne se perd du journal. */
    @Test fun aLockedJournalIsCompletedLater() {
        send("vrai", 1..2); val log = File(dir, Receiver.JOURNAL); val kept = log.readText(); log.delete(); log.mkdirs()
        send("vrai", 3..4); assertEquals(201, put(manifest(hd(1..4)))); log.delete(); log.writeText(kept); send("vrai", 5..5); assertEquals(204, put(manifest(hd(1..5), end = true)))
        // Bloqué jusqu'à la fermeture du logiciel : écrit à ce moment-là.
        val held = log.readText(); log.delete(); log.mkdirs(); send("vrai", 6..6); log.delete(); log.writeText(held); r.stop(); assertEquals(8, log.readLines().count { it.isNotBlank() }); log.writeText(held)
        File(dir, "morceaux/${name(6)}").delete()
        val lines = log.readLines().filter { it.isNotBlank() }; assertEquals(7, lines.size); assertTrue(Verifier(null).verify(dir).lines.joinToString("\n"), Verifier(null).verify(dir).ok)
    }

    /** Version légère sans marque de fin (0.8.0), ou en partie absente : la haute qualité entière suffit. */
    @Test fun reservationsAboutTheLightVersionDoNotLowerTheVerdict() {
        send("leger", 1..4); put(manifest((1..5).map { name(it) to seg("leger", it) }, "light"), "version-legere/manifest.json"); send("vrai", 1..5); put(manifest(hd(1..5), end = true))
        val report = Verifier(null).verify(dir); assertTrue(report.reasons.joinToString(), report.ok); assertTrue(report.lines.any { it.what == "Version légère" && "sans conséquence" in it.detail })
    }

    /** Aucun fichier envoyé après coup ne peut faire passer une vraie prise pour suspecte, ni bloquer son rapport. */
    @Test fun nothingSentAfterwardsSpoilsAGenuineReport() {
        send("vrai", 1..5); put(manifest(hd(1..5), end = true)); assertEquals(Assembler.State.COMPLETE, look().state)
        assertEquals(403, call("PUT", "/Temoin/$s/manifest-zzz.json", "{}".toByteArray()))
        assertEquals(201, call("PUT", "/Temoin/$s/manifest.tsr", "faux".toByteArray()))
        assertEquals(201, put(JSONObject().put("segments", JSONArray().put(JSONObject().put("file", "x"))), "manifest-avant.json")) // incohérent : gardé à part
        assertEquals(201, put(JSONObject().put("segments", 3), "version-legere/manifest.json"))
        assertEquals(201, put(manifest(hd(1..5), end = true).put("session", "2020-01-01_00-00-00"))); send("faux", 6..6)
        val report = Verifier(null).verify(dir); assertTrue(report.lines.joinToString("\n"), report.ok); assertFalse(report.stamped)
        assertTrue("PAS daté" in Verifier.html(report)); assertTrue(report.lines.any { "ignoré" in it.detail }); assertTrue(report.lines.any { "1 morceau(x) inconnu(s) du manifeste final" in it.detail })
        assertEquals(Assembler.State.COMPLETE, look().state)
    }

    /** Morceaux présents dans la vidéo mais annoncés par aucun manifeste : le rapport les cite, et ne conclut pas à une preuve complète. */
    @Test fun piecesNobodyVouchesForAreNamedInTheReport() {
        send("vrai", 1..3); put(manifest(hd(1..3))); send("faux", 4..5)
        val x = look(); assertEquals(genuine(1..3) + listOf("faux4", "faux5"), from(x.videos.single())); val v = x.videos.single()
        var report = Verifier(null).verify(dir); assertEquals(Verifier.Verdict.PARTIAL, report.verdict); assertTrue(report.reasons.joinToString(), report.reasons.any { "2 morceau(x) non couvert(s)" in it }); assertTrue(report.reasons.any { "fin de la prise" in it })
        assertTrue(report.lines.any { "seg_000004.mp4, seg_000005.mp4" in it.detail && "inchangé(s) depuis" in it.detail })
        assertTrue(report.lines.any { hex(sha(v.readBytes())) in it.detail && "MODIFIÉE" !in it.detail }) // l'empreinte de la vidéo montrée est dans le rapport
        v.appendBytes(ByteArray(8)); File(dir, "morceaux/${name(5)}").appendBytes(ByteArray(1)); report = Verifier(null).verify(dir)
        assertEquals(Verifier.Verdict.ANOMALY, report.verdict); assertTrue(report.lines.any { "MODIFIÉE" in it.detail }); assertTrue(report.lines.any { it.ok == false && "modifié sur cet ordinateur" in it.detail })
    }

    /** Un manifeste qui désigne un morceau d'un autre dossier ferait contrôler autre chose que ce que montre la vidéo. */
    @Test fun aManifestCannotPointAtAnotherFolder() {
        send("vrai", 1..3); send("leger", 1..4); send("faux", 4..4); val files = hd(1..3) + ("version-legere/${name(4)}" to seg("leger", 4))
        assertEquals(201, put(manifest(files, end = true))); assertFalse(File(dir, "manifest.json").exists()) // rangé à part dès son arrivée
        File(dir, "manifest.json").writeText(manifest(files, end = true).toString()) // dossier copié d'ailleurs
        val report = Verifier(null).verify(dir); assertEquals(Verifier.Verdict.ANOMALY, report.verdict); assertTrue(report.lines.any { "entrée inattendue" in it.detail })
        assertTrue(look().detail, "sans empreinte" in asm.process(s)!!.detail)
    }

    /** Faux morceaux déposés avant les vrais : le premier arrivé reste dans la vidéo principale, la version conforme au manifeste est gardée à côté, et c'est dit. */
    @Test fun aContestedPieceIsKeptInBothVersions() {
        send("vrai", 1..3); send("faux", 4..4); assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(4)}", seg("vrai", 4))); send("vrai", 5..5); put(manifest(hd(1..5), end = true))
        val x = look(); assertEquals(genuine(1..3) + "faux4" + "vrai5", from(x.videos[0])); assertEquals("$s - version contestee.mp4", x.videos[1].name); assertEquals(genuine(1..5), from(x.videos[1]))
        assertTrue(x.detail, "deux versions" in x.detail); assertEquals("Version contestée", Assembler.title(x.videos, 1))
        val report = Verifier(null).verify(dir); assertEquals(Verifier.Verdict.ANOMALY, report.verdict); assertTrue(report.lines.any { "correspond, elle, au manifeste" in it.detail })
    }

    /** Vidéo principale effacée, dates incohérentes : le rapport ne dit plus « complète ». */
    @Test fun whatIsMissingOrMisdatedIsSaid() {
        send("vrai", 1..5); put(manifest(hd(1..5), end = true)); assertTrue(Verifier(null).verify(dir).ok)
        File(dir, "morceaux/${name(3)}").delete(); var r1 = Verifier(null).verify(dir); assertEquals(Verifier.Verdict.PARTIAL, r1.verdict); assertTrue(r1.reasons.any { "1 morceau(x) annoncé(s) sur 5" in it })
        val other = File(dir.parentFile, "2019-01-01_10-00-00"); File(dir, "morceaux/${name(3)}").writeBytes(seg("vrai", 3)); dir.copyRecursively(other)
        r1 = Verifier(null).verify(other); assertEquals(Verifier.Verdict.PARTIAL, r1.verdict); assertTrue(r1.reasons.any { "nom du dossier" in it }); assertTrue(r1.dates.any { "rien n'est arrivé ici avant" in it })
    }

    /** Morceau chiffré piégé (en-tête sans fin) : refusé tout de suite, sans remplir la mémoire, et les autres morceaux font la vidéo. */
    @Test fun aBoobyTrappedPieceDoesNotStopTheOthers() {
        val id = Age.generate(); asm.identities = listOf(id)
        for (i in 1..3) assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(i)}.age", enc(seg("vrai", i), id)))
        val trap = "age-encryption.org/v1\n-> X25519 ".toByteArray() + ByteArray(30_000_000) { 'A'.code.toByte() }
        assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(4)}.age", trap)); send("faux", 5..5)
        val x = look(); assertEquals(genuine(1..3) + "faux5", from(x.videos.single())); assertTrue(x.detail, "1 morceau(x) abîmé(s)" in x.detail); assertTrue(x.detail, "en clair, alors que cette prise est chiffrée" in x.detail)
    }

    /** Dossier reçu d'un inconnu : le rapport n'écrit jamais à travers un lien vers un autre fichier de cet ordinateur. */
    @Test fun theReportNeverWritesThroughALink() {
        send("vrai", 1..2); put(manifest(hd(1..2), end = true)); val mine = File(cfg, "important.txt").apply { writeText("à moi") }; val out = File(dir, "rapport-verification.html")
        java.nio.file.Files.createSymbolicLink(out.toPath(), mine.toPath()); Verifier.write(Verifier(null).verify(dir), out)
        assertEquals("à moi", mine.readText()); assertTrue("Rapport de vérification" in out.readText()); assertFalse(java.nio.file.Files.isSymbolicLink(out.toPath()))
    }

    /** Un dossier au nom presque semblable ferait passer une fausse vidéo pour la suite d'une vraie prise. */
    @Test fun onlyRecordingNamesAreAccepted() {
        for (n in listOf("$s - caméra avant", "$s - partie 2", "${s}_", "${s}_AB", "autre", "2026-12-21")) assertEquals(n, 403, call("MKCOL", "/Temoin/${n.replace(" ", "%20")}/"))
        for (n in listOf("2026-12-21_10-00-01", "2026-12-21_10-00-00_k3m9x2pq")) assertEquals(n, 201, call("MKCOL", "/Temoin/$n/"))
    }

    /** Fichier complet ajouté à côté de vrais morceaux : le rapport ne s'appuie pas sur lui, puisque la vidéo n'en vient pas. */
    @Test fun aWholeFileAddedToPiecesProvesNothing() {
        send("vrai", 1..3); val w = File(cfg, "entier.mp4"); Mp4Join.join((1..N).map { Mp4Join.Piece(File(media, "faux/${name(it)}")) }, w)
        assertEquals(201, call("PUT", "/Temoin/$s/$s.mp4", w.readBytes()))
        put(manifest(emptyList(), end = true).put("complete", JSONArray().put(JSONObject().put("file", "$s.mp4").put("sha256", hex(sha(w.readBytes()))).put("durationMs", 6000))))
        assertEquals(genuine(1..3), from(look().videos.single())); val p = Verifier(null).verify(dir)
        assertFalse(p.title, p.ok); assertTrue(p.lines.joinToString("\n") { it.detail }, p.lines.any { "ce n'est pas elle qui a servi" in it.detail })
    }

    // ------------------------------------------------------------------ bloquer

    /** Morceau qui annonce une durée [times] fois plus longue que la sienne (la durée de chaque image est dans la table « stts »). */
    private fun stretched(kind: String, i: Int, times: Int) = seg(kind, i).also { b ->
        val t = java.nio.ByteBuffer.wrap(b)
        for (p in 4 until b.size - 4) if (String(b, p, 4, Charsets.ISO_8859_1) == "stts") for (k in 0 until t.getInt(p + 8)) (p + 16 + 8 * k).let { t.putInt(it, t.getInt(it) * times) }
    }

    /** Un seul morceau qui prétend durer des heures ferait une vidéo presque vide : écarté. */
    @Test fun aPieceThatClaimsToLastForHoursIsLeftOut() {
        send("vrai", 1..3); assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(4)}", stretched("faux", 4, 7200)))
        val x = look(); assertEquals(genuine(1..3), from(x.videos.single())); assertTrue(x.detail, "1 morceau(x) abîmé(s)" in x.detail)
        // Même annoncé par un manifeste : ce fichier est bien trop léger pour deux heures de vidéo.
        val trap = stretched("faux", 4, 7200); put(manifest(hd(1..3) + ("morceaux/${name(4)}" to trap)).also { it.getJSONArray("segments").getJSONObject(3).put("durationMs", Mp4Join.probe(File(dir, "morceaux/${name(4)}")).durationMs) })
        val y = look(); assertEquals(genuine(1..3), from(y.videos.single())); assertTrue(y.detail, "1 morceau(x) abîmé(s)" in y.detail)
    }

    /** Certains téléphones ne savent pas couper : un vrai morceau de deux minutes et demie, annoncé comme tel, fait une vraie vidéo. */
    @Test fun aLongPieceTheManifestVouchesForIsKept() {
        val f = File(cfg, "long.mp4"); sh("ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=160x90:rate=10", "-t", "150", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", f.path)
        assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(1)}", f.readBytes()))
        put(manifest(listOf("morceaux/${name(1)}" to f.readBytes()), end = true).also { it.getJSONArray("segments").getJSONObject(0).put("durationMs", 150_000) })
        val x = look(); assertEquals(x.detail, Assembler.State.COMPLETE, x.state); assertEquals(150.0, x.durationMs / 1000.0, 1.0)
    }

    /** Morceaux corrects un par un, mais dont l'ensemble ne peut pas faire une vidéo : quelques pièges sont écartés, une foule arrête la vidéo juste avant elle. */
    @Test fun piecesThatCannotBeJoinedDoNotLockTheRecording() {
        fun kept(n: Int, traps: Set<Int>) = Assembler.joinable((1..n).toList()) { l -> l.none { it in traps } }
        assertEquals((1..100).toList(), kept(100, emptySet())); assertEquals((1..100) - setOf(1, 50, 100), kept(100, setOf(1, 50, 100)))
        assertEquals((1..70).toList(), kept(5000, (71..5000).toSet())); assertEquals(emptyList<Int>(), kept(5, (1..5).toSet()))
        // Trop long tous ensemble : ce qui tient est gardé.
        assertEquals((1..40).toList(), Assembler.joinable((1..45).toList()) { it.size <= 40 }.sorted().take(40))
    }

    /** Éléments du manifeste qui ne sont pas ce qu'ils devraient être : ignorés, la prise reste assemblable. */
    @Test fun aMalformedManifestDoesNotLockTheRecording() {
        send("vrai", 1..3); put(manifest(hd(1..3), end = true).put("complete", JSONArray().put(12).put("x").put(JSONObject().put("file", 7)).put(JSONObject.NULL)))
        val x = look(); assertEquals(x.detail, genuine(1..3), from(x.videos.single())); Verifier(null).verify(dir)
    }

    /** Envoi « par bouts » avec une taille annoncée fausse : elle sert à garder de la place sur le disque, la dépasser arrête l'envoi. */
    @Test fun anUploadLargerThanAnnouncedIsRefused() {
        http.sslSocketFactory.createSocket("127.0.0.1", r.port).use { c ->
            c.soTimeout = 15_000; val o = c.getOutputStream()
            o.write("PUT /Temoin/$s/morceaux/${name(1)} HTTP/1.1\r\nHost: x\r\nAuthorization: $auth\r\nContent-Length: 10\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n".toByteArray())
            runCatching { repeat(20) { o.write("10000\r\n".toByteArray()); o.write(ByteArray(65536)); o.write("\r\n".toByteArray()) }; o.write("0\r\n\r\n".toByteArray()); o.flush() }
            val answer = runCatching { c.getInputStream().bufferedReader().readLine() }.getOrNull(); assertFalse("$answer", answer != null && " 201 " in "$answer ")
        }
        assertEquals(emptyList<String>(), File(dir, "morceaux").list()!!.filter { it.endsWith(".mp4") }); send("vrai", 1..1)
    }

    @Test fun unreadablePieceDoesNotLockTheRecording() {
        send("vrai", 1..5); put(manifest(hd(1..5)))
        assertEquals(201, call("PUT", "/Temoin/$s/morceaux/seg_000099.mp4.age", "x".toByteArray())); assertEquals(201, call("PUT", "/Temoin/$s/morceaux/seg_000098.mp4.age", enc(seg("faux", 1), Age.generate())))
        val x = look(); assertEquals(Assembler.State.PARTIAL, x.state); assertEquals(genuine(1..5), from(x.videos.single())); assertTrue(x.detail, "2 morceau(x) chiffré(s)" in x.detail)
    }

    @Test fun encryptedRecordingIsNeitherLockedByAnotherKeyNorReplacedByPlainPieces() {
        val id = Age.generate()
        for (i in 1..5) call("PUT", "/Temoin/$s/morceaux/${name(i)}.age", enc(seg("vrai", i), id)); put(manifest(hd(1..5)))
        send("faux", 6..6); call("PUT", "/Temoin/$s/morceaux/seg_000099.mp4.age", enc(seg("faux", 1), Age.generate()))
        assertEquals(Assembler.State.LOCKED, look().state); assertEquals(emptyList<String>(), videos)       // sans clé : jamais une vidéo faite du seul faux morceau
        asm.identities = listOf(Age.generate()); assertEquals(Assembler.State.LOCKED, look().state); assertEquals(emptyList<String>(), videos)
        asm.identities = listOf(id); val x = look(); assertEquals(genuine(1..5), from(x.videos.single()).take(5)); assertTrue(x.detail, "1 morceau(x) chiffré(s) avec une autre clé" in x.detail)
    }

    /** Vidéos fabriquées pour nuire : tables d'index absurdes. Écartées en un instant, sans gêner les vrais morceaux. */
    @Test(timeout = 60_000) fun maliciousIndexTablesAreLeftOut() {
        fun patch(i: Int, box: String, offset: Int, value: Int) = seg("faux", 1).also { b ->
            val p = (4 until b.size - 4).first { String(b, it, 4, Charsets.ISO_8859_1) == box }; java.nio.ByteBuffer.wrap(b).putInt(p + offset, value)
        }.let { assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(i)}", it)) }
        send("vrai", 1..3); put(manifest(hd(1..3)))
        patch(4, "stsz", 16, -1); patch(5, "stsz", 12, Int.MAX_VALUE); patch(6, "stsz", 8, 1 shl 30); patch(7, "mdhd", 16, 0); patch(8, "stts", 16, Int.MAX_VALUE)
        val huge = seg("faux", 1).also { b -> val p = (4 until b.size - 4).first { String(b, it, 4, Charsets.ISO_8859_1) == "stts" }; java.nio.ByteBuffer.wrap(b).putInt(p + 8, Int.MAX_VALUE).putInt(p + 12, Int.MAX_VALUE) }
        val t = System.nanoTime(); runCatching { Mp4Join.probe(File(cfg, "x.mp4").apply { writeBytes(huge) }) }; assertTrue((System.nanoTime() - t) / 1e9 < 0.5)
        // Index fait de millions d'éléments vides : refusé sans remplir la mémoire.
        val boxes = File(cfg, "boites.mp4"); fun index(n: Int) = boxes.outputStream().buffered().use { o -> val d = java.io.DataOutputStream(o); d.writeInt(8 + 8 * n); d.writeBytes("moov"); repeat(n) { d.writeInt(8); d.writeBytes("free") }; d.flush() }
        for (n in listOf(1_900_000, 4_000_000)) { index(n); assertTrue(runCatching { Mp4Join.probe(boxes) }.exceptionOrNull() is java.io.IOException) }
        val x = look(); assertEquals(genuine(1..3), from(x.videos.single())); assertTrue(x.detail, "5 morceau(x) abîmé(s)" in x.detail)
    }

    /** Faux manifeste fait de millions d'éléments vides : refusé pendant l'envoi, la réception continue. */
    @Test fun manifestThatWouldFillTheMemoryIsRefused() {
        assertEquals(413, call("PUT", "/Temoin/$s/manifest.json", ("{\"segments\":[" + "{},".repeat(5_000_000) + "{}]}").toByteArray()))
        assertEquals(413, call("PUT", "/Temoin/$s/manifest.json", ("{\"segments\":[" + "1,".repeat(5_000_000) + "1]}").toByteArray()))
        assertFalse(File(dir, "manifest.json").exists()); send("vrai", 1..1)
        // Un vrai manifeste de 24 h passe.
        val e = manifest(hd(1..1)).getJSONArray("segments").getJSONObject(0); val day = JSONObject().put("session", s).put("variant", "full").put("segments", JSONArray(List(45_000) { e }))
        assertEquals(201, call("PUT", "/Temoin/$s/manifest.json", day.toString(2).toByteArray()))
    }

    /** Le serveur s'est arrêté tout seul : il est relancé, avec le même port et le même certificat. */
    @Test fun aDeadServerIsRestarted() {
        send("vrai", 1..1); val f = Receiver::class.java.getDeclaredField("server").apply { isAccessible = true }
        (f.get(r) as com.sun.net.httpserver.HttpServer).stop(0)
        val end = System.nanoTime() + 20_000_000_000L; var ok = false
        while (!ok && System.nanoTime() < end) { ok = runCatching { call("PUT", "/Temoin/$s/morceaux/${name(2)}", seg("vrai", 2)) in 200..299 }.getOrDefault(false); if (!ok) Thread.sleep(200) }
        assertTrue(logs.joinToString("\n"), ok); assertTrue(logs.any { "relancée" in it }); val n = logs.count { "relancée" in it }; Thread.sleep(1_000); assertEquals(n, logs.count { "relancée" in it }) // une fois suffit
    }

    /** Envoi refusé, puis réseau perdu : la connexion est fermée au lieu de garder une place pour toujours. */
    @Test fun aRefusedUploadDoesNotKeepItsPlace() {
        r.silenceS = 1
        for (who in listOf(auth, "Basic aW5jb25udTppbmNvbm51")) http.sslSocketFactory.createSocket("127.0.0.1", r.port).use { c -> // le propriétaire, puis un inconnu
            c.soTimeout = 15_000; c.getOutputStream().apply { write(("PUT /interdit.mp4 HTTP/1.1\r\nHost: x\r\nAuthorization: $who\r\nContent-Length: 20000000\r\n\r\n" + "z".repeat(1000)).toByteArray()); flush() }
            val t = System.nanoTime(); try { while (c.getInputStream().read() >= 0) { /* réponse, puis fermeture */ } } catch (e: java.net.SocketTimeoutException) { throw AssertionError("connexion gardée") } catch (e: java.io.IOException) { /* coupée net */ }
            assertTrue((System.nanoTime() - t) / 1e9 < 10)
        }
    }

    /** Envoi refusé sur une liaison lente, mais vivante : le téléphone reçoit la raison du refus. */
    @Test fun aSlowPhoneSeesWhyItIsRefused() {
        r.silenceS = 3
        http.sslSocketFactory.createSocket("127.0.0.1", r.port).use { c ->
            c.soTimeout = 15_000; val o = c.getOutputStream(); o.write("PUT /interdit.mp4 HTTP/1.1\r\nHost: x\r\nAuthorization: $auth\r\nContent-Length: 600000\r\n\r\n".toByteArray())
            repeat(6) { o.write(ByteArray(100_000)); o.flush(); Thread.sleep(900) } // 5,4 s en tout : plus que le silence toléré
            assertEquals("HTTP/1.1 403 Forbidden", c.getInputStream().bufferedReader().readLine())
        }
    }

    /** Toutes les places des inconnus sont prises : un appareil qui a déjà donné le bon mot de passe entre quand même. */
    @Test fun aRecognisedDeviceEntersWhenStrangersFillEverything() {
        val me = java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress && !Receiver.isTailscale(it) }
        assumeTrue(me != null)
        // L'adresse vue par le logiciel, pas celle visée : Docker, par exemple, réécrit la première (machines de compilation).
        val seen = java.net.ServerSocket(0).use { p -> java.net.Socket(me, p.localPort).use { p.accept().use { it.inetAddress } } }
        assumeTrue(!seen.isLoopbackAddress && !Receiver.isTailscale(seen))
        java.net.ServerSocket(0).use { echo ->
            Thread { while (!echo.isClosed) runCatching { echo.accept().use { it.getOutputStream().write(7) } } }.apply { isDaemon = true; start() }
            val port = 26000 + (System.nanoTime() % 900).toInt()
            Gate(port, echo.localPort, strangers = 0) {}.use { g ->
                fun enter() = runCatching { java.net.Socket(me, port).use { it.soTimeout = 3_000; it.getInputStream().read() } }.getOrDefault(-1)
                assertEquals(-1, enter()); g.trust(seen.hostAddress); assertEquals(7, enter())
            }
        }
    }

    /** L'ordinateur vient de redémarrer, il ne reconnaît encore personne, et un inconnu garde toutes les places : le téléphone entre quand même. */
    @Test fun aNewcomerTakesThePlaceOfWhoeverHoldsTheMost() {
        val me = java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress && !Receiver.isTailscale(it) }
        assumeTrue(me != null); fun from(a: java.net.InetAddress?, port: Int) = java.net.Socket().apply { soTimeout = 3_000; a?.let { bind(java.net.InetSocketAddress(it, 0)) }; connect(java.net.InetSocketAddress(me, port), 2_000) }
        java.net.ServerSocket(0).use { echo ->
            Thread { while (!echo.isClosed) runCatching { val c = echo.accept(); Thread { runCatching { c.getOutputStream().write(7); c.getInputStream().read(); c.close() } }.start() } }.apply { isDaemon = true; start() }
            val port = 27000 + (System.nanoTime() % 900).toInt()
            Gate(port, echo.localPort, strangers = 4) {}.use {
                // Un seul appareil ici : ses propres connexions ne se chassent pas entre elles, il est limité comme avant.
                val held = List(4) { from(me, port) }; held.forEach { assertEquals(7, it.getInputStream().read()) }
                assertEquals(-1, runCatching { from(me, port).use { it.getInputStream().read() } }.getOrDefault(-1)); held.forEach { it.close() }
            }
        }
        // IPv6 : tout un réseau compte pour un appareil, et Internet n'entre pas. Adresses locales et de Tailscale : admises.
        fun ip(a: String) = java.net.InetAddress.getByName(a)
        assertEquals(Gate.who(ip("fe80::1")), Gate.who(ip("fe80::abcd:1"))); assertFalse(Gate.who(ip("fd00:1::1")) == Gate.who(ip("fd00:2::1"))); assertEquals("192.168.1.4", Gate.who(ip("192.168.1.4")))
        assertTrue(Gate.fromInternet(ip("2a01:e0a::1"))); for (a in listOf("fe80::1", "fd7a:115c:a1e0::1", "::1", "192.168.1.4", "100.64.0.1")) assertFalse(a, Gate.fromInternet(ip(a)))
    }

    // ------------------------------------------------------------------ coupures et copies

    /** Courant coupé entre la mise en place de la vidéo et la note qui la décrit : elle est reconnue, pas dupliquée. */
    @Test fun powerCutDuringPublicationLeavesNoDuplicate() {
        send("vrai", 1..5); put(manifest(hd(1..5), end = true)); assertEquals(Assembler.State.COMPLETE, look().state)
        val note = File(r.folder, "Videos/.temoin/$s.json"); val j = JSONObject(note.readText())
        note.writeText(j.put("signature", "").put("enCours", j.getJSONArray("videos")).put("videos", JSONArray()).toString())
        assertEquals(Assembler.State.COMPLETE, look().state); assertEquals(listOf("$s.mp4"), videos); assertFalse(JSONObject(note.readText()).has("enCours"))
    }

    /** Dossier copié d'un NAS : quelques morceaux seulement, et le fichier complet intact. */
    @Test fun wholeFileCompletesAPartialCopy() {
        send("vrai", 1..2); val w = File(cfg, "w.mp4"); Mp4Join.join((1..N).map { Mp4Join.Piece(File(media, "vrai/${name(it)}")) }, w); w.copyTo(File(dir, "$s.mp4"))
        put(manifest(hd(1..N), end = true).put("complete", JSONArray().put(JSONObject().put("file", "$s.mp4").put("sha256", hex(sha(w.readBytes()))).put("durationMs", 6000))))
        File(dir, Receiver.JOURNAL).delete()
        val x = look(); assertEquals(Assembler.State.COMPLETE, x.state); assertEquals(genuine(1..N), from(x.videos.single()))
    }

    /** Deux téléphones, deux clés de secours : le rapport essaie chacune. Sans la bonne, c'est « non contrôlé », pas une anomalie. */
    @Test fun proofReportTriesEveryKey() {
        val id = Age.generate(); for (i in 1..3) call("PUT", "/Temoin/$s/morceaux/${name(i)}.age", enc(seg("vrai", i), id)); put(manifest(hd(1..3), end = true))
        assertTrue(Verifier(listOf(Age.generate(), id)).verify(dir).ok)
        val other = Verifier(Age.generate()).verify(dir); assertFalse(other.ok); assertTrue(other.lines.none { it.ok == false }); assertTrue("contrôle incomplet" in Verifier.html(other))
    }

    /** Clé de secours entrée après une première vidéo incomplète : la vidéo est refaite toute seule, et l'écran demandait bien la clé. */
    @Test fun aKeyEnteredLaterCompletesTheVideo() {
        val id = Age.generate()
        val files = (1..3).map { "morceaux/${name(it)}" to seg("vrai", it) } + (4..6).map { "morceaux/${name(it)}.age" to enc(seg("vrai", it), id) }
        files.forEach { (n, b) -> assertEquals(201, call("PUT", "/Temoin/$s/$n", b)) }; assertEquals(201, put(manifest(files, end = true)))
        val a = look(); assertTrue(a.detail, a.needsKey && "entrez votre clé de secours" in a.detail); assertEquals(genuine(1..3), from(a.videos.single()))
        asm.identities = listOf(Age.generate()); assertTrue(look().needsKey)
        asm.identities += id; val b = look(); assertFalse(b.detail, b.needsKey); assertEquals(genuine(1..6), from(b.videos.single()))
    }

    /**
     * Prise arrachée, manifeste pas terminé : le voleur l'allonge, annonce un faux fichier complet et l'envoie en jouant sur les majuscules (sous
     * Windows et Mac, « Faux.mp4 » et « faux.mp4 » sont le même fichier). Absent du journal ne veut pas dire copié par le propriétaire.
     */
    @Test fun aFakeWholeFileNeverReplacesThePieces() {
        send("vrai", 1..4); put(manifest(hd(1..4))); assertEquals(genuine(1..4), from(look().videos.single()))
        val w = File(cfg, "entier.mp4"); Mp4Join.join((1..N).map { Mp4Join.Piece(File(media, "faux/${name(it)}")) }, w)
        assertEquals(201, call("PUT", "/Temoin/$s/Faux.mp4", w.readBytes()))
        java.nio.file.Files.createSymbolicLink(File(dir, "faux.mp4").toPath(), File(dir, "Faux.mp4").toPath()) // imite un disque qui ignore les majuscules
        put(manifest(hd(1..4) + hd(5..6, "faux"), end = true).put("complete", JSONArray().put(JSONObject().put("file", "faux.mp4").put("sha256", hex(sha(w.readBytes()))).put("durationMs", 6000))))
        val x = look(); assertEquals(Assembler.State.PARTIAL, x.state); assertEquals(genuine(1..4), from(x.videos.single()))
    }

    /** Clé entrée pendant que la vidéo incomplète est ouverte dans un lecteur (fichier verrouillé) : elle ressert dès la fermeture. */
    @Test fun aKeyEnteredWhileTheVideoIsOpenIsNotForgotten() {
        val id = Age.generate()
        val files = (1..3).map { "morceaux/${name(it)}" to seg("vrai", it) } + (4..6).map { "morceaux/${name(it)}.age" to enc(seg("vrai", it), id) }
        files.forEach { (n, b) -> assertEquals(201, call("PUT", "/Temoin/$s/$n", b)) }; assertEquals(201, put(manifest(files, end = true)))
        val v = look().videos.single().path; assumeTrue(runCatching { sh("chattr", "+i", v) }.isSuccess); asm.identities = listOf(id)
        try { runCatching { look() } } finally { sh("chattr", "-i", v) }
        val b = look(); assertFalse(b.detail, b.needsKey); assertEquals(genuine(1..6), from(b.videos.single()))
    }

    /** Manifeste coupé en route : refusé, l'ancien reste, et le bon est accepté ensuite. */
    @Test fun aTruncatedManifestIsRefused() {
        send("vrai", 1..2); val m = manifest(hd(1..2)).toString().toByteArray(); assertEquals(201, call("PUT", "/Temoin/$s/manifest.json", m))
        assertEquals(400, call("PUT", "/Temoin/$s/manifest.json", manifest(hd(1..3)).toString().toByteArray().let { it.copyOf(it.size - 40) }))
        assertArrayEquals(m, File(dir, "manifest.json").readBytes()); send("vrai", 3..3); assertEquals(204, put(manifest(hd(1..3), end = true)))
        assertFalse(File(dir, "journal-reception.txt").readText().contains("différent"))
    }

    /** Fichier du certificat bloqué un instant (antivirus) : l'identité de l'ordinateur ne change jamais, sinon tous les téléphones le refuseraient. */
    @Test fun aBlockedCertificateFileKeepsTheIdentity() {
        val f = File(cfg, "reglages/recepteur.p12"); val fp = r.fingerprint(); val aside = File(cfg, "reglages/ailleurs")
        assertTrue(f.renameTo(aside)); f.mkdirs() // illisible, comme un fichier verrouillé
        assertEquals(fp, r.fingerprint())
        Thread { Thread.sleep(900); f.delete(); aside.renameTo(f) }.start()
        assertEquals(fp, Receiver(File(cfg, "reglages")) {}.fingerprint()); assertFalse(File(cfg, "reglages/recepteur-illisible.p12").exists())
    }

    @Test fun theJournalNeverUsesLocalDigits() {
        val before = java.util.Locale.getDefault(); val b = seg("vrai", 1)
        try { java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG-u-nu-arab")); assertEquals(201, call("PUT", "/Temoin/$s/morceaux/seg_000001.mp4", b)) } finally { java.util.Locale.setDefault(before) }
        assertTrue(File(dir, "journal-reception.txt").readText().contains("\t${b.size} octets\t"))
    }

    // ------------------------------------------------------------------ relecture de sécurité du 28/12/2026

    private fun box(t: String, vararg b: ByteArray): ByteArray { val body = b.fold(ByteArray(0)) { a, x -> a + x }; return java.nio.ByteBuffer.allocate(8).putInt(body.size + 8).put(t.toByteArray(Charsets.ISO_8859_1)).array() + body }
    private fun ints(vararg v: Int): ByteArray { val b = java.nio.ByteBuffer.allocate(4 * v.size); v.forEach { b.putInt(it) }; return b.array() }
    private fun find(b: ByteArray, t: String, from: Int = 0) = (from until b.size - 4).first { String(b, it, 4, Charsets.ISO_8859_1) == t } - 4
    private fun cut(b: ByteArray, t: String, from: Int = 0): ByteArray { val p = find(b, t, from); return b.copyOfRange(p, p + java.nio.ByteBuffer.wrap(b).getInt(p)) }
    /** Vrai début de fichier, puis un index fabriqué : [n] octets que l'image et [sounds] pistes de son décrivent toutes. [early] : décalage d'affichage d'un premier son. */
    private fun forged(n: Int, sounds: Int, early: Int? = null, ts: Int = 1_000_000): ByteArray {
        val m = seg("faux", 1); val v = find(m, "trak"); val a = find(m, "trak", v + 8); val tkhd = cut(m, "tkhd", v); val dinf = cut(m, "dinf")
        fun trak(video: Boolean, off: Int) = (if (video) v else a).let { at -> box("trak", tkhd, box("mdia", box("mdhd", ints(0, 0, 0, ts, n, 0)), cut(m, "hdlr", at), box("minf", cut(m, if (video) "vmhd" else "smhd"), dinf, box("stbl", cut(m, "stsd", at),
            box("stts", ints(0, 1, n, 1)), early?.takeIf { !video }?.let { box("ctts", ints(1 shl 24, 2, 1, it, n - 1, 0)) } ?: ByteArray(0), box("stsc", ints(0, 1, 1, n, 1)), box("stsz", ints(0, 1, n)), box("stco", ints(0, 1, off)))))) }
        fun moov(off: Int) = box("moov", cut(m, "mvhd"), trak(true, off), *(1..sounds).map { trak(false, off) }.toTypedArray())
        val ftyp = box("ftyp", "isom".toByteArray(), ints(0)); val off = ftyp.size + moov(0).size + 8
        return ftyp + moov(off) + box("mdat", ByteArray(n) { 1 })
    }
    private fun extend(real: IntRange, fake: IntRange, end: Boolean = false) = manifest(hd(real) + fake.map { "morceaux/${name(it)}" to seg("faux", (it - 1) % 6 + 1) }, end = end).put("tracks", JSONArray(listOf("light")))
    private fun light(kind: String, r: IntRange, end: Boolean = false) = manifest(r.map { name(it) to seg(kind, (it - 1) % 6 + 1) }, "light", end)

    /** Une longueur piégée faisait tourner sans fin le seul fil qui assemble : plus aucune vidéo, d'aucun téléphone. */
    @Test(timeout = 60_000) fun aPieceThatWouldLoopForeverBlocksNobody() {
        val trap = seg("faux", 1).also { b -> byteArrayOf(0x99.toByte(), 0x8F.toByte(), -1, -1, -1, 0x7A).copyInto(b, find(b, "esds") + 12) }
        send("vrai", 1..3); put(manifest(hd(1..3))); assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(4)}", trap))
        assertEquals(genuine(1..3), from(look().videos.single()).take(3))
        val small = File(cfg, "boites.mp4"); small.outputStream().buffered().use { o -> repeat(4_000_000) { o.write(box("free")) } }
        val t = System.nanoTime(); assertTrue(runCatching { Mp4Join.probe(small) }.exceptionOrNull() is java.io.IOException); assertTrue("millions de boîtes vides", (System.nanoTime() - t) / 1e9 < 0.5)
    }

    /** Un million d'images en une seconde, décrites par vingt pistes de son : la vraie vidéo ne se faisait plus, mémoire pleine. */
    @Test(timeout = 60_000) fun piecesThatWouldFillTheMemoryAreLeftOut() {
        send("vrai", 1..5); put(manifest(hd(1..5))); val h = forged(1_000_000, 20); for (i in 6..9) assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(i)}", h))
        val x = look(); assertEquals(genuine(1..5), from(x.videos.single())); assertTrue(x.detail, "4 morceau(x) abîmé(s)" in x.detail)
    }

    /** Un son affiché onze heures avant l'image repoussait la vraie vidéo d'autant. */
    @Test fun aPieceThatStartsHoursEarlierIsLeftOut() {
        send("vrai", 1..5); put(manifest(hd(1..5))); assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(6)}", forged(1000, 1, early = -2_000_000_000, ts = 48_000)))
        val x = look(); assertEquals(genuine(1..5), from(x.videos.single())); assertEquals(4.9, x.durationMs / 1000.0, 0.3)
        assertEquals(5.0, sh("ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", x.videos.single().path).trim().toDouble(), 0.5)
    }

    /** Dossier d'origine effacé pour faire de la place, puis recréé avec de faux morceaux : la vraie vidéo, peut-être la seule, reste. */
    @Test fun aRecreatedFolderCannotReplaceTheVideo() {
        send("vrai", 1..5); put(manifest(hd(1..5), end = true)); assertEquals(Assembler.State.COMPLETE, look().state)
        dir.deleteRecursively(); asm.process(s); for (d in listOf("/$s", "/$s/morceaux")) assertEquals(201, call("MKCOL", "/Temoin$d/"))
        send("faux", 1..6); assertEquals(201, put(manifest(hd(1..6, "faux"), end = true)))
        repeat(2) { val x = look(); assertEquals(listOf("$s.mp4", "$s - arrivee ensuite.mp4"), x.videos.map { it.name }); assertEquals(genuine(1..5), from(x.videos[0])); assertTrue(x.detail, "sans contenir cette vidéo" in x.detail) }
        val report = Verifier(null).verify(dir); assertFalse("le rapport ne vaut pas pour elle", report.ok); assertTrue(report.lines.any { "n'en disent rien" in it.detail })
    }

    /** En Wi-Fi : la haute qualité était arrivée. Une fausse copie légère, complète, la faisait disparaître. */
    @Test fun aFakeLightCopyDoesNotRemoveTheRealVideo() {
        for (first in listOf(true, false)) {
            dir.deleteRecursively(); File(r.folder, "Videos").deleteRecursively(); for (d in listOf("/$s", "/$s/morceaux", "/$s/version-legere")) assertEquals(201, call("MKCOL", "/Temoin$d/"))
            send("vrai", 1..5); assertEquals(201, put(extend(1..5, IntRange.EMPTY))); if (first) look()
            assertEquals(204, put(extend(1..5, 6..12, end = true))); for (i in 1..12) assertEquals(201, call("PUT", "/Temoin/$s/version-legere/${name(i)}", seg("faux", (i - 1) % 6 + 1)))
            assertEquals(201, put(light("faux", 1..12, end = true), "version-legere/manifest.json"))
            val x = look(); val real = x.videos.single { from(it) == genuine(1..5) }
            if (first) assertEquals("déjà faite, elle garde son nom", "$s.mp4", real.name) else assertEquals("$s - haute qualite, incomplete.mp4", real.name)
        }
    }

    /** Dans la rue : la copie légère était arrivée. De faux morceaux de haute qualité, plus nombreux, prenaient son nom. */
    @Test fun fakeHighQualityDoesNotTakeThePlaceOfTheRealLightCopy() {
        send("leger", 1..5); assertEquals(201, put(light("leger", 1..5), "version-legere/manifest.json")); assertEquals(201, put(extend(1..5, IntRange.EMPTY))); look()
        assertEquals(204, put(extend(1..5, 6..14))); for (i in 6..14) assertEquals(201, call("PUT", "/Temoin/$s/morceaux/${name(i)}", seg("faux", (i - 1) % 6 + 1)))
        val x = look(); assertEquals("$s.mp4", x.videos[0].name); assertEquals((1..5).map { "leger$it" }, from(x.videos[0]))
    }

    /** Une suite plus longue, en copie légère seulement : elle va à côté de la vraie vidéo. */
    @Test fun aLongerFakeLightCopyDoesNotTakeTheMainName() {
        send("vrai", 1..3); assertEquals(201, put(extend(1..3, IntRange.EMPTY))); look()
        send("faux", 1..6, "version-legere"); assertEquals(201, put(light("faux", 1..6), "version-legere/manifest.json"))
        val x = look(); assertEquals("$s.mp4", x.videos[0].name); assertEquals(genuine(1..3), from(x.videos[0]))
    }

    /** Windows fabrique des noms courts : ils ne doivent pas ouvrir la prise d'un autre téléphone. Imité ici par un lien. */
    @Test fun aShortNameDoesNotOpenAnotherRecording() {
        assumeTrue("Windows : voir TrashTest", File.separatorChar == '/')
        java.nio.file.Files.createSymbolicLink(File(r.folder, "Temoin/2026-1~1").toPath(), dir.toPath()); send("vrai", 1..1)
        assertEquals(403, call("PUT", "/Temoin/2026-1~1/morceaux/${name(9)}", seg("faux", 1))); assertEquals(403, call("HEAD", "/Temoin/2026-1~1/")); assertEquals(listOf(name(1)), File(dir, "morceaux").list()!!.toList())
    }

    @Test fun theRootOfADiskCanReceive() {
        val other = Receiver(File(cfg, "autres-reglages")) {}; other.folder = File("/")
        assertEquals(File("/Temoin/$s/morceaux/${name(1)}"), other.resolve("/Temoin/$s/morceaux/${name(1)}")); assertEquals(null, other.resolve("/Temoin/../etc"))
    }

    /** Envoi laissé ouvert : il annonce [bytes] octets et n'en envoie que mille. */
    private fun open(i: Int, bytes: Long) = http.sslSocketFactory.createSocket("127.0.0.1", r.port).also { c ->
        c.soTimeout = 15_000; c.getOutputStream().apply { write("PUT /Temoin/$s/morceaux/${name(i)} HTTP/1.1\r\nHost: x\r\nAuthorization: $auth\r\nContent-Length: $bytes\r\nConnection: close\r\n\r\n".toByteArray()); write(ByteArray(1000)); flush() }
        Thread.sleep(500)
    }
    private fun java.net.Socket.answer() = getInputStream().bufferedReader().readLine()

    /** Une taille seulement annoncée ne prend la place de personne : un téléphone volé bloquait ainsi tous les autres, avec quelques octets. */
    @Test fun anAnnouncedSizeTakesNobodysPlace() {
        open(1, r.folder.usableSpace * 9 / 10).use { send("vrai", 3..3); assertTrue("il continue", File(dir, "morceaux").list()!!.any { name(1) in it }) }
        assertTrue("plus gros que le disque : refusé d'emblée", open(2, r.folder.usableSpace * 2).use { c -> runCatching { repeat(33) { c.getOutputStream().write(ByteArray(1 shl 20)) } }; " 507 " in c.answer() })
        assertFalse(logs.toString(), logs.drop(1).any { "Disque presque plein" in it } && logs.count { "Disque presque plein" in it } > 1)
    }

    /** « Changer le mot de passe (téléphone perdu ou volé) » arrête aussi l'envoi que ce téléphone a déjà commencé. */
    @Test fun aNewPasswordStopsWhatIsAlreadyArriving() {
        open(1, 5_000_000).use { c -> r.newPassword(); runCatching { repeat(6) { c.getOutputStream().write(ByteArray(1 shl 20)) } }; val a = c.answer(); assertTrue(a, " 401 " in a) }
        assertEquals(emptyList<String>(), File(dir, "morceaux").list()!!.toList())
    }

    /** Disque des vidéos débranché : dit à la première question du téléphone, donc avant de filmer. */
    @Test fun aMissingFolderIsSaidBeforeFilming() {
        assertEquals(200, call("HEAD", "/")); val away = File(cfg, "debranche"); assertTrue(r.folder.renameTo(away)); assertEquals(503, call("HEAD", "/")); assertTrue(logs.any { "introuvable" in it })
        away.renameTo(r.folder); assertEquals(200, call("HEAD", "/"))
    }

    // ------------------------------------------------------------------ deuxième relecture de sécurité

    private fun small(r: IntRange, end: Boolean = false) = assertTrue(put(light("leger", r, end), "version-legere/manifest.json") in 201..204)
    private fun announce(real: IntRange, fake: IntRange = IntRange.EMPTY, end: Boolean = false) = assertTrue(put(extend(real, fake, end)) in 201..204)
    private fun fakes(r: IntRange, sub: String = "morceaux") = r.forEach { assertEquals(201, call("PUT", "/Temoin/$s/$sub/${name(it)}", seg("faux", (it - 1) % 6 + 1))) }
    /** Fiche telle que l'écrivait la version 1.5.0 : rien n'y dit ce que contient chaque vidéo. */
    private fun oldRecord() = File(r.folder, "Videos/.temoin/$s.json").let { f -> val j = JSONObject(f.readText()); j.remove("annonce"); j.getJSONArray("videos").forEach { v -> (v as JSONObject).let { o -> listOf("contenu", "annonce", "dureeMs", "legere", "avant").forEach(o::remove) } }; f.writeText(j.toString()) }
    private fun shown() = File(r.folder, "Videos").listFiles { f -> f.name.endsWith(".mp4") }!!.associate { it.name.removePrefix(s) to from(it) }

    /** Filmée sans réseau, envoyée au retour : la haute qualité s'annonce avant la copie légère, et la remplace. Même coupée plus de deux minutes. */
    @Test fun aTakeSentAfterwardsEndsAsOneVideo() {
        announce(1..5); small(1..5); send("leger", 1..3); assertEquals("coupure", Assembler.State.PARTIAL, look().state)
        send("leger", 4..5); small(1..5, end = true); announce(1..5, end = true); assertEquals(Assembler.State.LIGHT, asm.process(s)!!.state)
        send("vrai", 1..5); val x = look(); assertEquals(Assembler.State.COMPLETE, x.state); assertEquals(mapOf(".mp4" to genuine(1..5)), shown())
    }

    /** Téléphone d'avant : sa liste de la haute qualité n'arrive qu'après la copie légère. Attendre un instant, au lieu d'assembler sans savoir. */
    @Test fun aLightCopyAloneWaitsForTheListOfTheVideo() {
        small(1..5, end = true); send("leger", 1..5); assertEquals(Assembler.State.RECEIVING, asm.process(s)!!.state)
        announce(1..5, end = true); assertEquals(Assembler.State.LIGHT, asm.process(s)!!.state)
        send("vrai", 1..5); look(); assertEquals(mapOf(".mp4" to genuine(1..5)), shown())
    }

    /**
     * Vidéo faite par la version 1.5.0, dossier d'origine effacé pour faire de la place, avant ou après la mise à jour : un téléphone pris le recrée, et la vraie
     * disparaissait. Son contenu n'est noté nulle part : elle n'est jamais remplacée, quoi qu'il arrive et combien de fois que ce soit.
     */
    @Test fun aVideoMadeByTheVersionBeforeIsNeverReplaced() {
        for (first in listOf(true, false)) for (end in listOf(true, false)) {
            asm = Assembler({ r.folder }, { logs += it }, clock = { System.currentTimeMillis() + ahead }); dir.deleteRecursively(); File(r.folder, "Videos").deleteRecursively(); for (d in listOf("/$s", "/$s/morceaux")) assertEquals(201, call("MKCOL", "/Temoin$d/"))
            send("vrai", 1..4); announce(1..4, end = end); look(); oldRecord(); if (first) asm.process(s); dir.deleteRecursively()
            for (d in listOf("/$s", "/$s/morceaux")) assertEquals(201, call("MKCOL", "/Temoin$d/")); fakes(1..6); announce(IntRange.EMPTY, 1..6, end)
            repeat(3) { look() }; fakes(7..7); repeat(2) { look() }; assertEquals("$first $end", genuine(1..4), shown()[".mp4"])
        }
    }

    /** La même, prise prolongée par de faux morceaux dans un dossier intact. */
    @Test fun aVideoOfUnknownContentIsNeverReplaced() {
        send("vrai", 1..4); announce(1..4); look(); oldRecord(); announce(1..4, 5..9); fakes(5..9); look()
        assertEquals(genuine(1..4), shown()[".mp4"])
    }

    /** Prise faite dans la rue par la version 1.5.0 ; sa haute qualité arrive après la mise à jour : deux vidéos, rien de perdu, et rien n'est dit suspect. */
    @Test fun aLightCopyMadeByTheVersionBeforeStaysBesideTheVideo() {
        announce(1..5); small(1..5, end = true); send("leger", 1..5); announce(1..5, end = true); assertEquals(Assembler.State.LIGHT, look().state); oldRecord()
        send("vrai", 1..5); val x = look(); assertEquals(mapOf(".mp4" to (1..5).map { "leger$it" }, " - arrivee ensuite.mp4" to genuine(1..5)), shown())
        assertEquals(Assembler.State.COMPLETE, x.state); assertFalse(x.detail, "prudence" in x.detail || "Attention" in x.detail); assertTrue(x.detail, "version précédente du logiciel" in x.detail)
    }

    /** Copie légère rangée à côté : la liste prolongée par le voleur ne devient pas « ce qui était annoncé avant ». */
    @Test fun aLightCopyKeptBesideRemembersWhatWasAnnounced() {
        send("vrai", 1..3); announce(1..4); look(); small(1..6); send("leger", 1..6); look()
        assertEquals(mapOf(".mp4" to genuine(1..3), " - version legere.mp4" to (1..6).map { "leger$it" }), shown())
        announce(1..4, 5..12); fakes(7..7, "version-legere"); look(); send("vrai", 4..4); fakes(5..12); announce(1..4, 5..12, end = true); look()
        assertTrue(shown().toString(), shown().any { (n, l) -> "version legere" in n && l.containsAll((1..6).map { "leger$it" }) })
    }

    /** De faux morceaux de haute qualité, numérotés plus loin et jamais annoncés, cachaient la vraie copie légère. */
    @Test fun unannouncedPiecesDoNotHideTheLightCopy() {
        send("leger", 1..3); small(1..3); fakes(5..9); look()
        assertTrue(shown().toString(), shown().values.any { l -> l == (1..3).map { "leger$it" } })
    }

    /** Dossier d'origine effacé pour faire de la place, puis « Renvoyer » depuis le téléphone : c'est la même vidéo, pas une seconde. */
    @Test fun theSameVideoSentAgainIsNotADouble() {
        send("vrai", 1..5); announce(1..5, end = true); val whole = look().videos.single().readBytes(); dir.deleteRecursively(); asm.process(s); assertEquals(201, call("MKCOL", "/Temoin/$s/"))
        assertEquals(201, put(extend(1..5, IntRange.EMPTY, end = true).put("complete", JSONArray().put(JSONObject().put("file", "$s.mp4").put("bytes", whole.size).put("sha256", hex(sha(whole)))))))
        assertEquals(201, call("PUT", "/Temoin/$s/$s.mp4", whole)); val x = look(); assertEquals(mapOf(".mp4" to genuine(1..5)), shown()); assertFalse(x.detail, "Attention" in x.detail)
    }

    /** La copie légère restée à côté est supprimée à la main : la vidéo, elle, est toujours là. */
    @Test fun removingTheVideoBesideIsNotRemovingTheVideo() {
        send("vrai", 1..3); announce(1..4); look(); small(1..6); send("leger", 1..6); assertEquals(Assembler.State.PARTIAL, look().state)
        File(r.folder, "Videos/$s - version legere.mp4").delete(); val x = look(); assertEquals(Assembler.State.PARTIAL, x.state); assertEquals(listOf("$s.mp4"), x.videos.map { it.name })
        File(r.folder, "Videos/$s.mp4").delete(); assertEquals(Assembler.State.REMOVED, look().state)
    }

    /** Vidéo à côté, devenue inutile, mais retenue par un lecteur : elle part au passage suivant, et jamais « Supprimer » ne l'oublie. */
    @Test fun aVideoHeldOpenIsRemovedLater() {
        fun start() { send("vrai", 1..3); announce(1..5); small(1..5, end = true); send("leger", 1..5); announce(1..5, end = true); look(); assertTrue(" - haute qualite, incomplete.mp4" in shown()) }
        start(); asm.remove = { false }; send("vrai", 4..5); assertEquals(listOf("$s.mp4"), look().videos.map { it.name }); assertEquals(2, videos.size)
        val bin = ArrayList<String>(); assertEquals(null, asm.delete(s) { bin += it.name; it.deleteRecursively() }); assertEquals(emptyList<String>(), videos); assertEquals(3, bin.size)
        for (d in listOf("/$s", "/$s/morceaux", "/$s/version-legere")) assertEquals(201, call("MKCOL", "/Temoin$d/"))
        start(); send("vrai", 4..5); look(); assertEquals(2, videos.size); asm.remove = { it.delete() }; look(); assertEquals(listOf("$s.mp4"), videos)
    }

    // ------------------------------------------------------------------ troisième relecture de sécurité

    /** Il suffisait d'annoncer la fin pour qu'une fausse copie légère, plus longue, prenne le nom de la vraie vidéo. */
    @Test fun announcingTheEndDoesNotGiveTheMainName() {
        send("vrai", 1..5); announce(1..5); look(); fakes(1..12, "version-legere"); assertEquals(201, put(light("faux", 1..12), "version-legere/manifest.json")); look()
        announce(1..5, end = true); look(); assertEquals(genuine(1..5), shown()[".mp4"])
    }

    /** Supprimée par erreur, puis remise à sa place par la personne : c'est la même, pas une seconde. */
    @Test fun aVideoPutBackIsNotADouble() {
        send("vrai", 1..5); announce(1..5, end = true); look(); val t = Trash({ r.folder }); assertEquals(null, asm.delete(s) { t.take(it, bin = false) }); assertEquals(emptyList<String>(), videos)
        for ((n, to) in listOf(s to "Temoin", "$s.mp4" to "Videos")) assertTrue(File(t.folder, n).renameTo(File(r.folder, "$to/$n")))
        look(); assertEquals(listOf("$s.mp4"), videos); assertEquals(null, asm.delete(s) { t.take(it, bin = false) }); assertEquals(emptyList<String>(), videos)
    }

    /** « Renvoyer » vers un ordinateur qui n'avait que le début : la vidéo entière, qui peut aussi venir d'un voleur, reste avec les morceaux ; la carte le dit. */
    @Test fun aWholeVideoSentLaterIsMentioned() {
        send("vrai", 1..2); announce(1..2); look(); val whole = File(cfg, "entiere.mp4"); Mp4Join.join((1..5).map { Mp4Join.Piece(File(media, "vrai/${name(it)}")) }, whole); val b = whole.readBytes()
        assertEquals(204, put(extend(1..5, IntRange.EMPTY, end = true).put("complete", JSONArray().put(JSONObject().put("file", "$s.mp4").put("bytes", b.size).put("sha256", hex(sha(b)))))))
        assertEquals(201, call("PUT", "/Temoin/$s/$s.mp4", b)); val x = look(); assertEquals(mapOf(".mp4" to genuine(1..2)), shown()); assertTrue(x.detail, "vidéo entière est arrivée ensuite" in x.detail)
        val stamp = File(r.folder, "Videos/$s.mp4").lastModified(); look(); assertEquals("pas refaite sans fin", stamp, File(r.folder, "Videos/$s.mp4").lastModified())
    }

    /** Fin déjà reçue, réponse perdue, puis la même liste sans sa fin : ni contenu « différent », ni fichier à part. */
    @Test fun aShorterListIsNotSuspicious() {
        send("vrai", 1..5); announce(1..5, end = true); announce(1..3); announce(1..5); assertEquals(setOf("manifest.json", "morceaux", "version-legere", Receiver.JOURNAL), dir.list()!!.toSet())
        assertTrue(Verifier(null).verify(dir).ok); assertEquals("une liste qui contredit reste à part", 201, put(extend(1..2, 3..3)))
    }

    /** Tout effacé à la main pour faire de la place : le téléphone doit l'apprendre, sinon il supprimerait la dernière copie. Ailleurs, dans l'ancien dossier, elle est toujours là. */
    @Test fun thePhoneLearnsWhereItsVideosReallyAre() {
        fun said() = http.newCall(Request.Builder().url("https://127.0.0.1:${r.port}/Temoin/$s/").header("Authorization", auth).head().build()).execute().use { it.header("X-Temoin-Prise") }
        val old = r.folder; assertEquals("gardee", said()); r.folder = File(cfg, "grand-disque").apply { mkdirs() }; assertEquals("dans l'ancien dossier", "ailleurs", said()); assertEquals(emptyList<String>(), r.takesHere())
        r.folder = old; assertEquals("gardee", said()); File(old, "Temoin").deleteRecursively(); assertEquals("absente", said()); assertEquals(emptyList<String>(), r.takesHere())
        old.renameTo(File(cfg, "debranche")); assertEquals("disque débranché : on ne sait pas", null, said()); assertEquals(null, r.takesHere())
    }

    // ------------------------------------------------------------------ quatrième relecture de sécurité

    /** « Renvoyer » : la liste des morceaux [r], et un fichier entier [kind]. */
    private fun whole(kind: String, r: IntRange) {
        val f = File(cfg, "entiere.mp4"); Mp4Join.join(r.map { Mp4Join.Piece(File(media, "$kind/${name(it)}")) }, f); val b = f.readBytes()
        assertTrue(put(extend(1..5, IntRange.EMPTY, end = true).put("complete", JSONArray().put(JSONObject().put("file", "$s.mp4").put("bytes", b.size).put("sha256", hex(sha(b)))))) in 201..204)
        assertEquals(201, call("PUT", "/Temoin/$s/$s.mp4", b))
    }
    /** Copie légère arrivée en entier, haute qualité annoncée : une prise faite dans la rue. */
    private fun street() { announce(1..5); small(1..5, end = true); send("leger", 1..5); announce(1..5, end = true); assertEquals(Assembler.State.LIGHT, look().state) }
    private fun again() { dir.deleteRecursively(); asm.process(s); for (d in listOf("/$s", "/$s/morceaux", "/$s/version-legere")) assertEquals(201, call("MKCOL", "/Temoin$d/")) }

    /** Rien ne relie un fichier entier aux morceaux de la vraie liste : le voleur l'envoie sous elle, et la vraie copie légère disparaissait. */
    @Test fun aFakeWholeFileDoesNotReplaceTheLightCopy() {
        street(); again(); whole("faux", 1..5); repeat(2) { look() }
        assertEquals((1..5).map { "leger$it" }, shown()[".mp4"]); assertEquals(2, videos.size)
    }

    /** Autre dossier choisi, logiciel resté ouvert : « Supprimer » disait « mis à la corbeille » et laissait la vidéo dans l'ancien. */
    @Test fun aVideoOfAnotherFolderIsNotOfferedForRemoval() {
        send("vrai", 1..5); announce(1..5, end = true); look(); val old = r.folder; assertEquals(1, asm.recordings.size)
        r.folder = File(cfg, "grand-disque").apply { mkdirs() }; assertEquals(emptyList<Assembler.Recording>(), asm.recordings)
        val bin = ArrayList<String>(); assertTrue(asm.delete(s) { bin += it.name; true } != null); assertEquals(emptyList<String>(), bin)
        r.folder = old; assertEquals(listOf(s), asm.recordings.map { it.name })
    }

    /** Copie légère de la version 1.5.0 à sa place, et la bonne vidéo, « arrivee ensuite », rangée ailleurs : la carte restait « Complète ». */
    @Test fun theGoodVideoTakenAwayCanBeMadeAgain() {
        street(); oldRecord(); send("vrai", 1..5); assertEquals(Assembler.State.COMPLETE, look().state); assertTrue(File(r.folder, "Videos/$s - arrivee ensuite.mp4").delete())
        assertEquals(Assembler.State.REMOVED, look().state); assertEquals(Assembler.State.COMPLETE, asm.process(s, force = true)!!.state)
        assertEquals(mapOf(".mp4" to (1..5).map { "leger$it" }, " - arrivee ensuite.mp4" to genuine(1..5)), shown())
    }

    /** Vidéo de la version 1.5.0 et fausse « arrivee ensuite » : la carte dit à laquelle se fier. */
    @Test fun theCardSaysWhichVideoToTrust() {
        send("vrai", 1..5); announce(1..5, end = true); look(); oldRecord(); again(); fakes(1..6); announce(IntRange.EMPTY, 1..6, end = true)
        val x = look(); assertEquals(genuine(1..5), shown()[".mp4"]); assertTrue(x.detail, "fiez-vous à « $s.mp4 »" in x.detail)
    }

    /** Vidéo entière envoyée à un ordinateur qui n'avait qu'un bout de la copie légère, ou toute la copie légère : la carte n'en disait rien. */
    @Test fun aWholeVideoSentLaterIsMentionedBesideALightCopy() {
        for (all in listOf(false, true)) {
            asm = Assembler({ r.folder }, { logs += it }, clock = { System.currentTimeMillis() + ahead }); File(r.folder, "Videos").deleteRecursively(); again()
            if (all) street() else { small(1..3); send("leger", 1..3); look() }
            whole("vrai", 1..5); val x = look(); assertTrue("$all ${x.detail}", "vidéo entière est arrivée ensuite" in x.detail); assertEquals(setOf(".mp4"), shown().keys)
            assertEquals("dit une seule fois", x.detail, look().detail); assertEquals(1, x.detail.split("vidéo entière est arrivée").size - 1)
        }
    }

    /** Copie légère devenue illisible sur le disque : la haute qualité déjà arrivée est montrée quand même. */
    @Test fun anUnreadableLightCopyDoesNotHideTheVideo() {
        announce(1..6); small(1..4, end = true); send("leger", 1..4); look()
        (1..4).forEach { File(dir, "version-legere/${name(it)}").let { f -> f.writeBytes(ByteArray(f.length().toInt())) } }
        send("vrai", 1..5); val x = look(); assertEquals(x.detail, Assembler.State.PARTIAL, x.state); assertTrue(shown().toString(), genuine(1..5) in shown().values); assertTrue((1..4).map { "leger$it" } in shown().values)
    }

    /** Vidéo de Videos tenue par un lecteur ou un antivirus : le rapport le dit, au lieu de l'oublier et de conclure « complète ». */
    @Test fun aVideoHeldOpenStaysInTheReport() {
        send("vrai", 1..5); announce(1..5, end = true); look(); oldRecord(); again(); fakes(1..6); announce(IntRange.EMPTY, 1..6, end = true); look()
        fun report(held: Boolean) = Verifier(null).apply { if (held) opening = { if (it.parentFile.name == "Videos") throw java.io.FileNotFoundException(it.path) } }.verify(dir)
        val free = report(false); val held = report(true); assertEquals(free.verdict, held.verdict); assertEquals(Verifier.Verdict.PARTIAL, held.verdict)
        assertEquals(2, held.lines.count { "Videos/" in it.what && "ouvert dans un autre logiciel" in it.detail && "MODIFIÉE" !in it.detail })
    }

    /** Ancien Témoin encore ouvert pendant la mise à jour : il tient l'entrée. La réception démarre toute seule dès qu'il est quitté. */
    @Test(timeout = 60_000) fun receptionStartsOnceTheOldProgramIsClosed() {
        val c = File(cfg, "nouveau"); Receiver(c) {}.apply { port = r.port; folder = File(cfg, "ailleurs") }
        val app = AppState(c, retryMs = 200); app.start(); Thread.sleep(700); assertFalse(app.receiver.running); assertEquals("dit une fois", 1, app.logs.count { "Quittez" in it })
        r.stop(); while (!app.receiver.running) Thread.sleep(50); app.stop()
    }
}
