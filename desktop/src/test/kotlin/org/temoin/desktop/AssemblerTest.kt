package org.temoin.desktop

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.temoin.Age
import org.temoin.Mp4Join
import java.io.File
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory

/** Assemblage automatique sur l'ordinateur, avec de vraies vidéos (ffmpeg) rangées comme le fait le téléphone. */
class AssemblerTest {
    companion object {
        private const val N = 6; private const val SEG_FRAMES = 30 // 6 morceaux d'une seconde
        private lateinit var media: File
        private var ready = false
        private fun sh(vararg c: String): String { val p = ProcessBuilder(*c).redirectErrorStream(true).start(); val o = p.inputStream.bufferedReader().readText(); check(p.waitFor() == 0) { o }; return o }

        @BeforeClass @JvmStatic fun prepare() {
            ready = runCatching { sh("ffmpeg", "-version") }.isSuccess
            if (!ready) return
            media = createTempDirectory("assembleur").toFile()
            for ((name, size) in listOf("hd" to "320x180", "leger" to "160x90")) {
                File(media, name).mkdirs()
                sh("ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=$size:rate=30", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-t", "$N",
                    "-c:v", "libx264", "-preset", "ultrafast", "-g", "30", "-keyint_min", "30", "-sc_threshold", "0", "-bf", "0", "-pix_fmt", "yuv420p", "-c:a", "aac",
                    "-f", "segment", "-segment_time", "1", "-segment_time_delta", "0.02", "-reset_timestamps", "1", "-segment_start_number", "1", File(media, "$name/seg_%06d.mp4").path)
            }
        }
        private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        private fun images(f: File) = sh("ffmpeg", "-loglevel", "error", "-i", f.path, "-map", "0:v:0", "-f", "framemd5", "-").lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.substringAfterLast(',').trim() }
    }

    private lateinit var box: File
    private var now = System.currentTimeMillis()
    private val logs = ArrayList<String>()
    private lateinit var asm: Assembler
    private val s = "2026-12-21_10-00-00"
    private val dir get() = File(box, "Temoin/$s")
    private val videos get() = File(box, "Videos").listFiles { f -> f.name.endsWith(".mp4") }.orEmpty().map { it.name }.sorted()

    @Before fun setUp() { assumeTrue(ready); box = createTempDirectory("reception").toFile(); asm = Assembler({ box }, { logs += it }, clock = { now }) }
    @After fun tearDown() { if (::box.isInitialized) box.deleteRecursively() }

    /** Dépose des morceaux et leur manifeste, comme le téléphone. [listed] : morceaux inscrits au manifeste. */
    private fun put(kind: String, sent: Iterable<Int>, listed: Int = N, finished: Boolean = true, id: Age.Identity? = null, sub: String = if (kind == "hd") "morceaux" else "version-legere",
                    manifest: String = if (kind == "hd") "manifest.json" else "version-legere/manifest.json", startUs: Boolean = true) {
        val d = File(dir, sub).apply { mkdirs() }
        for (i in sent) {
            val src = File(media, "$kind/seg_%06d.mp4".format(i))
            if (id == null) src.copyTo(File(d, src.name), overwrite = true) else Age.encryptFile(src, File(d, src.name + ".age"), listOf(id.publicKey))
        }
        val segs = JSONArray(); var chain = ByteArray(32)
        for (i in 1..listed) {
            val f = File(media, "$kind/seg_%06d.mp4".format(i)); val h = sha(f.readBytes()); chain = sha(chain + h)
            segs.put(JSONObject().put("file", (if (kind == "hd") "$sub/" else "") + f.name).put("durationMs", 967).put("sha256", hex(h)).put("chain", hex(chain)).also { if (startUs) it.put("startUs", (i - 1) * 1_000_000L) })
        }
        if (listed > 0) File(dir, manifest).writeText(JSONObject().put("session", s).put("variant", kind).put("segments", segs).also { if (finished) it.put("finishedAtMs", now) }.toString())
        dir.walk().filter { it.isFile }.forEach { it.setLastModified(now - 1000) }
    }
    private fun run(force: Boolean = false) = asm.process(s, force)!!
    private fun later(min: Long) { now += min * 60_000 }
    private fun original(kind: String) = (1..N).flatMap { images(File(media, "$kind/seg_%06d.mp4".format(it))) }

    /** Supprimée : vidéo, morceaux et rapport partent ensemble, sinon elle se referait. Les autres fichiers restent. */
    @Test fun aDeletedRecordingNeverComesBack() {
        put("hd", 1..N); assertEquals(Assembler.State.COMPLETE, run().state)
        val mine = File(box, "Videos/vacances.mp4").apply { writeText("à moi") }
        val bin = ArrayList<String>()
        assertEquals("corbeille refusée : tout reste", true, asm.delete(s) { false } != null && dir.isDirectory && File(box, "Videos/$s.mp4").isFile)
        assertEquals(null, asm.delete(s) { bin += it.name; it.deleteRecursively() })
        assertEquals(listOf("$s.mp4", s), bin)
        assertEquals(listOf("vacances.mp4"), videos); assertTrue(mine.isFile); assertTrue(asm.recordings.isEmpty())
        assertEquals(null, asm.process(s))
    }

    /** Dossier supprimé à la main : dit une fois. Disque débranché ou autre dossier choisi : personne n'est alarmé. */
    @Test fun aFolderDeletedByHandIsNoticedButAnUnpluggedDiskIsNot() {
        val gone = ArrayList<String>(); var where = box; val a = Assembler({ where }, { }, clock = { now }, onGone = { gone += it })
        put("hd", 1..N); a.process(s); a.vanished(); assertTrue(gone.isEmpty())
        where = File(box, "ailleurs"); a.vanished(); a.vanished(); assertTrue("autre dossier", gone.isEmpty())
        where = box; a.vanished(); val aside = File(box.path + "-debranche"); assertTrue(box.renameTo(aside)); a.vanished(); assertTrue("disque débranché", gone.isEmpty())
        aside.renameTo(box); a.vanished(); File(box, "Temoin").deleteRecursively(); a.vanished(); now += 11 * 60_000; a.vanished(); assertEquals("tout effacé à la main", listOf(s), gone)
    }

    /** Tout déplacé à la main, puis le nouveau dossier indiqué au logiciel : rien n'a disparu, et le téléphone ne reviendrait pas sur l'annonce. */
    @Test fun aFolderMovedByHandAlarmsNobody() {
        val gone = ArrayList<String>(); var where = box; val a = Assembler({ where }, { }, clock = { now }, onGone = { gone += it })
        put("hd", 1..N); a.process(s); a.vanished(); val there = createTempDirectory("ailleurs").toFile(); assertTrue(File(box, "Temoin").renameTo(File(there, "Temoin")))
        a.vanished(); now += 5 * 60_000; a.vanished(); where = there; repeat(3) { now += 11 * 60_000; a.vanished() }; assertTrue("$gone", gone.isEmpty()); there.deleteRecursively()
    }

    @Test fun aRecordingStillArrivingCannotBeDeleted() {
        put("hd", 1..3, listed = 3, finished = false); assertEquals(Assembler.State.RECEIVING, run().state)
        assertTrue(asm.delete(s) { it.deleteRecursively() } != null); assertTrue(dir.isDirectory)
    }

    @Test fun finishedRecordingBecomesOneIdenticalVideo() {
        put("hd", 1..N)
        val r = run()
        assertEquals(Assembler.State.COMPLETE, r.state)
        assertEquals(listOf("$s.mp4"), videos)
        assertEquals(original("hd"), images(r.videos[0]))
        assertEquals(N * 1000.0, r.durationMs.toDouble(), 60.0)
        val stamp = r.videos[0].lastModified()
        assertEquals(Assembler.State.COMPLETE, run().state); assertEquals(stamp, r.videos[0].lastModified()) // rien de neuf : pas de nouveau travail
        assertTrue(File(box, "Videos").list()!!.none { it.startsWith(".en-cours") })
    }

    @Test fun nothingIsAssembledTooEarlyThenInterruptedRecordingIsSaved() {
        put("hd", 1..3, listed = 2, finished = false) // téléphone détruit : le 3e morceau est arrivé, pas le manifeste qui l'annonce
        assertEquals(Assembler.State.RECEIVING, run().state); assertEquals(emptyList<String>(), videos)
        later(3)
        val r = run()
        assertEquals(Assembler.State.PARTIAL, r.state); assertEquals(listOf("$s.mp4"), videos)
        assertEquals(3 * SEG_FRAMES, images(r.videos[0]).size)
        assertTrue(r.detail, r.detail.contains("1 morceau(x) sans empreinte"))
        // Le téléphone avait seulement perdu le réseau : la suite arrive, la vidéo est refaite en entier.
        put("hd", 1..N)
        val full = run()
        assertEquals(Assembler.State.COMPLETE, full.state); assertEquals(listOf("$s.mp4"), videos); assertEquals(N * SEG_FRAMES, images(full.videos[0]).size)
    }

    @Test fun lightVersionIsReadyFirstThenReplacedByFullQuality() {
        put("leger", 1..N); put("hd", 1..2) // en 4G : la HD attend le Wi-Fi
        val r = run()
        assertEquals(Assembler.State.LIGHT, r.state); assertEquals(160, Mp4Join.probe(r.videos[0]).width); assertEquals(N * SEG_FRAMES, images(r.videos[0]).size)
        put("hd", 1..4)
        val stamp = r.videos[0].lastModified(); assertEquals(Assembler.State.LIGHT, run().state); assertEquals(stamp, r.videos[0].lastModified())
        put("hd", 1..N)
        val full = run()
        assertEquals(Assembler.State.COMPLETE, full.state); assertEquals(listOf("$s.mp4"), videos); assertEquals(320, Mp4Join.probe(full.videos[0]).width)
    }

    @Test fun lightVersionFillsWhatIsMissingWhenPhoneIsDestroyed() {
        put("hd", 1..3, listed = 3, finished = false); put("leger", 1..5, listed = 5, finished = false)
        later(3)
        val r = run()
        assertEquals(Assembler.State.PARTIAL, r.state)
        // UNE vidéo montre tout ce qui est arrivé, d'un bout à l'autre ; les passages en haute qualité sont à côté.
        assertEquals(listOf("$s - haute qualite, incomplete.mp4", "$s.mp4"), videos); assertEquals("$s.mp4", r.videos[0].name); assertEquals(5000.0, r.durationMs.toDouble(), 60.0)
        assertEquals(original("leger").take(5 * SEG_FRAMES), images(r.videos[0])); assertEquals(original("hd").take(3 * SEG_FRAMES), images(r.videos[1]))
        assertEquals(listOf("Regarder", "Haute qualité (incomplète)"), r.videos.indices.map { Assembler.title(r.videos, it) }); assertTrue(r.detail, "celle qui montre le plus" in r.detail)
        // Tout finit par arriver, après la coupure : la haute qualité devient la vidéo principale. La copie légère d'avant montrait deux secondes que
        // la liste n'annonçait pas encore : rien ne prouve que ce sont les mêmes, elle reste donc à côté.
        put("leger", 1..N); put("hd", 1..N)
        val full = run(); assertEquals(Assembler.State.COMPLETE, full.state); assertEquals(listOf("$s - version legere.mp4", "$s.mp4"), videos); assertEquals("$s.mp4", full.videos[0].name)
        assertEquals(original("hd"), images(full.videos[0])); assertEquals(original("leger").take(5 * SEG_FRAMES), images(full.videos[1])); assertTrue(full.detail, "gardé à côté" in full.detail)
    }

    /** Annoncée en entier avant la coupure, la haute qualité remplace tout, une fois arrivée. */
    @Test fun whatWasAnnouncedBeforeTheCutReplacesTheLightCopy() {
        put("hd", 1..1, listed = 5, finished = false); put("leger", 1..5, listed = 5, finished = false); later(3)
        assertEquals("$s.mp4", run().videos[0].name); assertEquals(160, Mp4Join.probe(File(box, "Videos/$s.mp4")).width)
        put("leger", 1..N); put("hd", 1..N); assertEquals(Assembler.State.COMPLETE, run().state); assertEquals(listOf("$s.mp4"), videos)
        assertEquals(320, Mp4Join.probe(File(box, "Videos/$s.mp4")).width)
    }

    @Test fun aFewMoreSecondsAreNotWorthASmallImage() {
        fun main(light: Int, high: Int) = Assembler.lightIsMain(light * 1_000_000L, high * 1_000_000L)
        assertFalse("coupé net : deux secondes d'avance", main(62, 60)); assertFalse(main(12, 10)); assertFalse(main(60, 60))
        assertTrue("dehors : presque rien en haute qualité", main(60, 10)); assertTrue(main(5, 3)); assertTrue(main(70, 60))
    }

    /** Une image de moins par morceau, dans la copie légère : sur une longue prise, elle montre quand même tout. */
    @Test fun tinyGapsBetweenPiecesDoNotAddUp() {
        put("leger", 1..N); put("hd", 1..2)
        val m = File(dir, "version-legere/manifest.json"); val j = JSONObject(m.readText()); val a = j.getJSONArray("segments")
        for (i in 0 until N) a.getJSONObject(i).put("durationMs", 967 - 300) // en tout, près de deux secondes
        m.writeText(j.toString()); assertEquals(Assembler.State.LIGHT, run().state)
    }

    /** Copie légère arrêtée en route, en 4G : la suite est arrivée en haute qualité. Le début seul ne passe pas pour toute la vidéo. */
    @Test fun aLightCopyThatStoppedEarlyIsNotTheWholeVideo() {
        put("leger", 1..2, listed = 2); put("hd", 3..N)
        assertEquals(Assembler.State.RECEIVING, run().state); later(3)
        val r = run(); assertEquals(Assembler.State.PARTIAL, r.state); assertEquals(4 * SEG_FRAMES, images(r.videos[0]).size); assertEquals(320, Mp4Join.probe(r.videos[0]).width)
        put("hd", 1..N); assertEquals(Assembler.State.COMPLETE, run().state); assertEquals(listOf("$s.mp4"), videos)
    }

    /** Quelques secondes manquent en haute qualité, et la version légère s'arrête plus tôt : la haute qualité reste la vidéo principale. */
    @Test fun theVideoThatShowsMostIsTheMainOne() {
        put("hd", listOf(1, 2, 4, 5, 6), listed = N, finished = false); put("leger", 1..3, listed = 3, finished = false); later(3)
        val r = run(); assertEquals(listOf("$s.mp4", "$s - version legere.mp4"), r.videos.map { it.name }); assertEquals(5 * SEG_FRAMES, images(r.videos[0]).size); assertEquals(320, Mp4Join.probe(r.videos[0]).width)
        assertTrue(r.detail, "1 passage(s) manquent en haute qualité" in r.detail)
        put("hd", 1..N); assertEquals(Assembler.State.COMPLETE, run().state); assertEquals(listOf("$s.mp4"), videos)
    }

    /** Caméra ou encodeur perdu quelques secondes : tout est arrivé, mais la vidéo saute un passage, et le logiciel le dit. */
    @Test fun aPassageThatWasNotFilmedIsAnnounced() {
        put("hd", 1..N); val m = File(dir, "manifest.json"); val j = JSONObject(m.readText()); val a = j.getJSONArray("segments")
        for (i in 3 until N) a.getJSONObject(i).put("startUs", a.getJSONObject(i).getLong("startUs") + 2_600_000L); m.writeText(j.toString())
        val r = run(); assertEquals(Assembler.State.COMPLETE, r.state); assertEquals(N * SEG_FRAMES, images(r.videos.single()).size)
        assertTrue(r.detail, "La vidéo saute 1 passage(s), 2 s en tout : le téléphone n'a rien filmé" in r.detail)
    }

    @Test fun damagedOrForgedPieceIsLeftOutAndReported() {
        put("hd", 1..N)
        File(media, "hd/seg_000005.mp4").copyTo(File(dir, "morceaux/seg_000002.mp4"), overwrite = true)       // remplacé par un autre passage
        File(dir, "morceaux/seg_000004.mp4").let { f -> val b = f.readBytes(); f.writeBytes(b.copyOf(b.size / 2)) } // abîmé
        val r = run()
        assertEquals(Assembler.State.PARTIAL, r.state); assertTrue(r.detail, r.detail.contains("2 morceau(x) abîmé(s)"))
        assertEquals(4 * SEG_FRAMES, images(r.videos[0]).size)
    }

    @Test fun encryptedRecordingWaitsForTheKey() {
        val id = Age.generate()
        put("hd", 1..N, id = id)
        assertEquals(Assembler.State.LOCKED, run().state); assertEquals(emptyList<String>(), videos)
        asm.identities = listOf(Age.generate())
        assertEquals(Assembler.State.LOCKED, run().state); assertEquals(emptyList<String>(), videos)
        asm.identities = listOf(Age.generate(), id)
        val r = run()
        assertEquals(Assembler.State.COMPLETE, r.state); assertEquals(original("hd"), images(r.videos[0]))
        assertTrue(File(box, "Videos").list()!!.none { it.startsWith(".en-cours") }) // aucune copie en clair oubliée
    }

    @Test fun userFilesAreNeverOverwrittenAndDeletedVideoStaysDeleted() {
        File(box, "Videos").mkdirs(); val mine = File(box, "Videos/$s.mp4").apply { writeText("ma propre vidéo") }
        put("hd", 1..N)
        val r = run()
        assertEquals("ma propre vidéo", mine.readText()); assertEquals("$s (2).mp4", r.videos[0].name)
        r.videos[0].delete()
        assertEquals(Assembler.State.REMOVED, run().state); assertFalse(File(box, "Videos/$s (2).mp4").exists())
        assertEquals(Assembler.State.COMPLETE, run(force = true).state); assertEquals("ma propre vidéo", mine.readText()) // recréée sur demande
    }

    @Test fun dualCameraGivesOneVideoPerCamera() {
        put("hd", 1..N); put("hd", 1..N, sub = "morceaux-avant", manifest = "manifest-avant.json")
        assertEquals(Assembler.State.COMPLETE, run().state); assertEquals(listOf("$s - camera avant.mp4", "$s.mp4"), videos)
    }

    /** Dossier copié d'un NAS : seulement le fichier complet et son manifeste. */
    @Test fun completeFileAloneIsUsed() {
        put("hd", emptyList(), finished = false); whole()
        val r = run()
        assertEquals(Assembler.State.COMPLETE, r.state); assertEquals(N * SEG_FRAMES, images(r.videos[0]).size)
    }

    private fun whole(content: String = "hd") {
        val whole = File(dir, "$s.mp4"); Mp4Join.join((1..N).map { Mp4Join.Piece(File(media, "$content/seg_%06d.mp4".format(it))) }, whole)
        val m = File(dir, "manifest.json"); val j = JSONObject(m.readText())
        j.put("complete", JSONArray().put(JSONObject().put("file", whole.name).put("sha256", hex(sha(whole.readBytes()))).put("durationMs", 6000))); m.writeText(j.toString())
    }

    // ------------------------------------------------------------------ téléphone saisi : il connaît le mot de passe et envoie n'importe quoi

    /** Note l'arrivée de fichiers dans le journal de l'ordinateur, comme le récepteur. */
    private fun journal(vararg paths: String, note: String = "") = paths.forEach { p ->
        File(dir, Receiver.JOURNAL).appendText("2026-12-21T10:00:00.000+01:00\t$p\t1 octets\tsha256=${hex(sha(File(dir, p).readBytes()))}\tdepuis 100.64.0.2$note\n")
    }
    private fun pieces(r: IntRange, sub: String = "morceaux") = r.map { "$sub/seg_%06d.mp4".format(it) }.toTypedArray()
    private fun edit(f: File, block: (JSONObject) -> Unit) { val j = JSONObject(f.readText()); block(j); f.writeText(j.toString()); f.setLastModified(now - 500) }
    private fun forge(i: Int, from: Int, kind: String = "hd") = File(media, "$kind/seg_%06d.mp4".format(from)).copyTo(File(dir, "morceaux/seg_%06d.mp4".format(i)), overwrite = true)

    /** Prise interrompue : 5 morceaux arrivés, 3 seulement annoncés. Un faux manifeste envoyé ensuite contredit les 2 derniers. */
    @Test fun forgedManifestCannotRemoveWhatArrivedBefore() {
        put("hd", 1..5, listed = 3, finished = false); journal("manifest.json", note = "  (3 morceaux inscrits)"); journal(*pieces(1..5))
        later(3); val before = run(); assertEquals(5 * SEG_FRAMES, images(before.videos[0]).size)
        put("hd", emptyList(), listed = 6, finished = true)
        edit(File(dir, "manifest.json")) { j -> for (i in 3..5) j.getJSONArray("segments").getJSONObject(i).put("sha256", "0".repeat(64)) }
        journal("manifest.json", note = "  (6 morceaux inscrits, ${Receiver.END_MARK})"); later(3)
        val r = run()
        assertEquals(Assembler.State.PARTIAL, r.state); assertEquals(5 * SEG_FRAMES, images(r.videos[0]).size)
        assertTrue(r.detail, r.detail.contains("2 morceau(x) contredit(s)"))
    }

    /** Fin annoncée trop tôt par un tiers : les derniers morceaux, arrivés avant cette annonce, restent dans la vidéo. */
    @Test fun earlyForgedEndDoesNotDropTheLastPieces() {
        put("hd", 1..5, listed = 3, finished = false); journal("manifest.json", note = "  (3 morceaux inscrits)"); journal(*pieces(1..5))
        put("hd", emptyList(), listed = 3, finished = true); journal("manifest.json", note = "  (3 morceaux inscrits, ${Receiver.END_MARK})")
        val r = run()
        assertEquals(listOf("$s.mp4"), videos); assertEquals(5 * SEG_FRAMES, images(r.videos[0]).size); assertEquals(Assembler.State.PARTIAL, r.state)
        // La vraie suite, arrivée après : à part, et signalée. La vidéo principale n'est pas touchée.
        put("hd", 6..6, listed = 3, finished = true); journal(*pieces(6..6))
        later(3); val after = run()
        assertEquals(listOf("$s - suite non verifiee.mp4", "$s.mp4"), videos); assertEquals(5 * SEG_FRAMES, images(File(box, "Videos/$s.mp4")).size)
        assertTrue(after.detail, after.detail.contains("suite non verifiee"))
    }

    /** Prise terminée et assemblée : de faux morceaux ajoutés à la fin n'entrent pas dans la vidéo. */
    @Test fun extraPiecesNeverEnterAFinishedVideo() {
        put("hd", 1..4, listed = 4); journal(*pieces(1..4)); journal("manifest.json", note = "  (4 morceaux inscrits, ${Receiver.END_MARK})")
        val r = run(); assertEquals(Assembler.State.COMPLETE, r.state); val stamp = r.videos[0].lastModified(); val sha = hex(sha(r.videos[0].readBytes()))
        forge(5, 1).setLastModified(now); journal(*pieces(5..5))
        assertEquals(Assembler.State.COMPLETE, run().state); assertEquals(listOf("$s.mp4"), videos); assertEquals(stamp, r.videos[0].lastModified()) // pas de travail à chaque envoi
        later(3); val after = run()
        assertEquals(Assembler.State.COMPLETE, after.state); assertEquals(sha, hex(sha(File(box, "Videos/$s.mp4").readBytes())))
        assertEquals(listOf("$s - suite non verifiee.mp4", "$s.mp4"), videos); assertEquals(SEG_FRAMES, images(File(box, "Videos/$s - suite non verifiee.mp4")).size)
    }

    /** Un faux morceau envoyé après l'annonce de la vraie empreinte est écarté ; le vrai, reçu ensuite, prend sa place. */
    @Test fun genuinePieceWinsOverAForgedOneSentFirst() {
        put("hd", 1..3); journal("manifest.json", note = "  ($N morceaux inscrits, ${Receiver.END_MARK})"); journal(*pieces(1..3))
        forge(4, 1); journal(*pieces(4..4))
        put("hd", 5..N); journal(*pieces(5..N)); later(3)
        val r = run(); assertEquals(Assembler.State.PARTIAL, r.state); assertEquals(5 * SEG_FRAMES, images(r.videos[0]).size); assertTrue(r.detail, r.detail.contains("1 morceau(x) abîmé(s)"))
        File(media, "hd/seg_000004.mp4").copyTo(File(dir, "morceaux/seg_000004.mp4${Receiver.OTHER}20261221-100100-000"))
        val full = run(); assertEquals(Assembler.State.COMPLETE, full.state); assertEquals(original("hd"), images(full.videos[0]))
    }

    /** Un faux « fichier complet » ne remplace jamais les morceaux arrivés pendant la prise. */
    @Test fun forgedWholeFileIsIgnoredWhenPiecesAreHere() {
        put("hd", 1..3, listed = 3, finished = false); journal("manifest.json", note = "  (3 morceaux inscrits)"); journal(*pieces(1..3)); later(3)
        assertEquals(3 * SEG_FRAMES, images(run().videos[0]).size)
        put("hd", emptyList(), listed = N, finished = true); whole("leger") // « il manque des morceaux, mais voici la vidéo complète »
        journal("manifest.json", note = "  ($N morceaux inscrits, ${Receiver.END_MARK})"); journal("$s.mp4"); later(3)
        val r = run(); assertEquals(Assembler.State.PARTIAL, r.state); assertEquals(listOf("$s.mp4"), videos); assertEquals(3 * SEG_FRAMES, images(r.videos[0]).size); assertEquals(320, Mp4Join.probe(r.videos[0]).width)
    }

    /** Morceaux effacés pour faire de la place, ou abîmés par le disque : la bonne vidéo n'est pas remplacée par une moins bonne. */
    @Test fun goodVideoSurvivesTheLossOfItsPieces() {
        put("hd", 1..N); put("leger", 1..N)
        val r = run(); assertEquals(Assembler.State.COMPLETE, r.state); val sha = hex(sha(r.videos[0].readBytes()))
        fun same(what: String) { later(5); val x = run(); assertEquals(what, Assembler.State.COMPLETE, x.state); assertEquals(what, listOf("$s.mp4"), videos); assertEquals(what, sha, hex(sha(x.videos[0].readBytes()))) }
        File(dir, "morceaux/seg_000002.mp4").let { it.writeBytes(it.readBytes().copyOf(5000)) }; same("un morceau abîmé")
        File(dir, "morceaux/seg_000003.mp4").delete(); same("un morceau effacé")
        File(dir, "morceaux").deleteRecursively(); same("tous les morceaux HD effacés")
        assertEquals(Assembler.State.COMPLETE, run(force = true).state); assertEquals(sha, hex(sha(File(box, "Videos/$s.mp4").readBytes())))
    }

    @Test fun hdRequestedEarlyIsNotUndoneByTheNextPiece() {
        put("leger", 1..N); put("hd", 1..2); assertEquals(Assembler.State.LIGHT, run().state)
        val both = listOf("$s - haute qualite, incomplete.mp4", "$s.mp4") // la vidéo entière reste la principale, la HD déjà là s'ajoute
        assertEquals(Assembler.State.PARTIAL, run(force = true).state); assertEquals(both, videos); assertEquals(N * SEG_FRAMES, images(File(box, "Videos/$s.mp4")).size)
        put("hd", 3..3); assertEquals(Assembler.State.PARTIAL, run().state); assertEquals(both, videos)
        put("hd", 4..N); assertEquals(Assembler.State.COMPLETE, run().state); assertEquals(listOf("$s.mp4"), videos)
    }

    @Test fun piecesWithoutPositionFromOlderAppAreJoinedInOrder() {
        put("hd", 1..N, startUs = false)
        assertEquals(Assembler.State.COMPLETE, run().state); assertEquals(original("hd"), images(File(box, "Videos/$s.mp4")))
    }

    /** Chaîne complète : le récepteur prévient l'assembleur, qui travaille tout seul en arrière-plan. */
    @Test fun worksByItselfInTheBackground() {
        put("hd", 1..N); val a = Assembler({ box }, { logs += it }); a.start()
        try {
            val end = System.currentTimeMillis() + 15_000
            while (a.recordings.firstOrNull()?.state != Assembler.State.COMPLETE && System.currentTimeMillis() < end) Thread.sleep(100)
            assertEquals(logs.joinToString("\n"), Assembler.State.COMPLETE, a.recordings.firstOrNull()?.state); assertNotNull(File(box, "Videos/$s.mp4").takeIf { it.isFile })
        } finally { a.stop() }
    }
}
