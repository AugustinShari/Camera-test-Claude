package org.temoin

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Entretien des prises terminées : rien ne reste à moitié fait après un arrêt brutal, un changement de réglage ou un plantage. */
class UpkeepTest {
    private val S = "2026-12-21_10-00-00"
    private val root = createTempDir(); private val s = File(root, S)
    private val pc = object : Destination { override val id = "pc"; override val label = "Ordinateur"; override val assembles = true; override fun put(remotePath: String, file: File) {}; override fun test() = "" }
    @After fun clean() { RecorderState.currentSession.value = null; RecorderState.finalizing.value = emptySet(); RecorderState.decoy.value = false; root.deleteRecursively() }

    private fun piece(n: Int, dir: String = "morceaux") = File(s, "$dir/seg_%06d.mp4".format(n)).apply { parentFile!!.mkdirs(); writeText("vidéo $dir $n") }
    private fun manifest(f: String = "manifest.json") = JSONObject(File(s, f).readText())
    private fun files(m: JSONObject) = m.getJSONArray("segments").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("file") } }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Le manifeste lui-même est illisible après la coupure : le carnet suffit à tout retrouver, y compris les autres vidéos annoncées, sans quoi l'ordinateur refuserait la suite. */
    @Test fun theNotebookAloneIsEnough() {
        val c = ProofChain(s.apply { mkdirs() }, S, false, "full", tracks = listOf("avant", "light")); for (i in 1..3) c.add(piece(i), (i - 1) * 2_000_000L, 2_000_000L)
        val before = manifest(); File(s, "manifest.json").writeBytes(ByteArray(900))
        Upkeep.run(root, emptyList(), listOf(pc)) { 2_000L }; val m = manifest()
        assertEquals("""["avant","light"]""", m.getJSONArray("tracks").toString()); assertTrue(m.has("finishedAtMs")); assertEquals((1..3).map { "morceaux/seg_%06d.mp4".format(it) }, files(m))
        assertEquals("ce que l'ordinateur a déjà reçu ne change pas", before.getJSONArray("segments").getJSONObject(0).toString(), m.getJSONArray("segments").getJSONObject(0).toString())
    }

    /** Batterie vide ou app tuée en pleine prise : le manifeste écrit par intervalles est en retard, les derniers morceaux n'y sont pas. */
    @Test fun aRecordingCutShortIsClosedAtTheNextStart() {
        val c = ProofChain(s.apply { mkdirs() }, S, false, "full", tracks = listOf("avant"))
        for (i in 1..5) c.add(piece(i), (i - 1) * 2_000_000L, 2_000_000L)
        piece(6) // fermé juste avant la coupure, jamais inscrit
        File(s, "morceaux/seg_000007.mp4").writeText(""); File(s, ".video-complete.part").writeText("illisible"); File(s, ".manifest.json.carnet").appendText("""{"file":"mor""") // ligne coupée
        assertFalse(manifest().has("finishedAtMs"))

        assertEquals(null, Upkeep.run(root, emptyList(), listOf(pc)) { if (it.length() > 0) 2_000L else 0L })
        val m = manifest(); assertTrue(m.has("finishedAtMs")); assertTrue(m.getBoolean("interrupted")); assertEquals("""["avant"]""", m.getJSONArray("tracks").toString())
        assertEquals((1..6).map { "morceaux/seg_%06d.mp4".format(it) }, files(m))
        assertEquals(10_000_000L, m.getJSONArray("segments").getJSONObject(5).getLong("startUs"))
        // La chaîne d'empreintes reste celle que vérifie l'ordinateur.
        var chain = ByteArray(32)
        for (i in 0 until 6) m.getJSONArray("segments").getJSONObject(i).let { e -> val h = sha(File(s, e.getString("file")).readBytes()); assertEquals(hex(h), e.getString("sha256")); chain = sha(chain + h); assertEquals("maillon $i", hex(chain), e.getString("chain")) }
        assertFalse("fichier complet illisible retiré", File(s, ".video-complete.part").exists()); assertFalse(File(s, ".manifest.json.carnet").exists())

        val before = File(s, "manifest.json").readText(); Upkeep.run(root, emptyList(), listOf(pc)) { 2_000L }
        assertEquals("une prise terminée ne change plus", before, File(s, "manifest.json").readText())
    }

    @Test fun theRecordingInProgressIsLeftAlone() {
        val c = ProofChain(s.apply { mkdirs() }, S, false, "full"); c.add(piece(1), 0, 2_000_000); File(s, ".video-complete.part").writeText("en cours")
        for (busy in listOf({ RecorderState.currentSession.value = S }, { RecorderState.currentSession.value = null; RecorderState.finalizing.value = setOf(S) })) {
            busy(); Upkeep.run(root, listOf(Age.generate().let { Age.parseRecipient(it.recipient) }), listOf(pc)) { 2_000L }
            assertTrue(File(s, "morceaux/seg_000001.mp4").exists()); assertTrue(File(s, ".video-complete.part").exists()); assertFalse(manifest().has("finishedAtMs"))
        }
    }

    /** Chiffrement activé alors que des vidéos attendent encore en clair : elles sont chiffrées puis envoyées, sans renvoyer ce qui l'était déjà. */
    @Test fun videosFilmedBeforeEncryptionAreEncryptedThenSent() {
        ProofChain(s.apply { mkdirs() }, S, false, "full").run { add(piece(1), 0, 2_000_000); add(piece(2), 2_000_000, 2_000_000); finish() }
        UploadPlan.markDone(File(s, "morceaux/seg_000001.mp4"), "pc", "")
        val clear = File(s, "morceaux/seg_000002.mp4").readBytes(); val id = Age.generate()
        assertEquals("rien ne part en clair", 1, UploadPlan.pending(root, "pc", false, true, encrypt = true, assembling = true).size) // le manifeste
        assertEquals(null, Upkeep.run(root, listOf(Age.parseRecipient(id.recipient)), listOf(pc)))
        assertFalse(File(s, "morceaux/seg_000002.mp4").exists())
        // Déjà reçue : chiffrée aussi, un voleur ne doit plus rien pouvoir lire. Sa marque la suit, elle ne repart pas.
        assertFalse(File(s, "morceaux/seg_000001.mp4").exists()); assertTrue(File(s, "morceaux/seg_000001.mp4.age").exists())
        val sealed = File(s, "morceaux/seg_000002.mp4.age"); val out = File(root, "relu"); sealed.inputStream().use { i -> out.outputStream().use { o -> Age.decrypt(i, o, id) } }; assertArrayEquals(clear, out.readBytes()); out.delete()
        assertEquals(listOf("seg_000002.mp4.age"), UploadPlan.pending(root, "pc", false, true, encrypt = true, assembling = true).map { it.name }.filter { "seg" in it })
    }

    /** Ordinateur seul relié : il ne reçoit jamais le fichier complet, qui restait donc lisible sur le téléphone alors que l'app disait « chiffrée ». */
    @Test fun noVideoStaysReadableOnceEncryptionIsOn() {
        ProofChain(s.apply { mkdirs() }, S, false, "full").run { add(piece(1), 0, 2_000_000); finish() }
        val whole = File(s, "$S.mp4").apply { writeText("entière") }; UploadPlan.markDone(File(s, "morceaux/seg_000001.mp4"), "pc", "")
        fun summary() = SessionSummary.of(root, s, listOf("pc"), emptySet(), setOf("pc"))
        val keys = listOf(Age.parseRecipient(Age.generate().recipient))
        RecorderState.currentSession.value = "2026-12-21_11-00-00"; Upkeep.run(root, keys, listOf(pc)); assertTrue("pas pendant une autre prise", whole.exists()); assertFalse("encore lisible, donc pas « chiffrée »", summary().encrypted)
        RecorderState.currentSession.value = null; Upkeep.run(root, keys, listOf(pc)); assertFalse(whole.exists()); assertTrue(summary().encrypted); assertEquals(null, summary().playable)
    }

    /** Prise terminée par la version 0.8.0 (sans marque de fin), déjà horodatée : la mise à jour ne doit pas toucher au manifeste. */
    @Test fun recordingsFromTheOldVersionKeepTheirTimestamp() {
        val m = File(s.apply { mkdirs() }, "manifest.json")
        ProofChain(s, S, false, "full").run { add(piece(1), 0, 2_000_000); addComplete("$S.mp4", ByteArray(32), 10, 2_000) }
        val before = m.readText(); assertFalse("finishedAtMs" in before); val tsr = File(s, "manifest.tsr").apply { writeText("horodatage") }
        Upkeep.run(root, emptyList(), listOf(pc)) { 2_000L }; assertEquals(before, m.readText()); assertFalse(Upkeep.stampsWanted(root, "https://horodatage.exemple"))
        // Pas encore horodatée : terminée, mais jamais présentée comme coupée net.
        tsr.delete(); Upkeep.run(root, emptyList(), listOf(pc)) { 2_000L }; assertTrue(manifest().has("finishedAtMs")); assertFalse(manifest().has("interrupted"))
        assertTrue("horodatage à redemander", Upkeep.stampsWanted(root, "https://horodatage.exemple")); assertFalse(Upkeep.stampsWanted(root, ""))
    }

    @Test fun marksFollowAnEncryptedFile() {
        val f = piece(1).also { s.mkdirs() }; UploadPlan.markDone(f, "webdav", ""); Upkeep.seal(f, listOf(Age.parseRecipient(Age.generate().recipient)))
        val a = File(s, "morceaux/seg_000001.mp4.age"); assertTrue(a.exists()); assertFalse(f.exists()); assertTrue(UploadPlan.marked(a, "webdav")); assertFalse(UploadPlan.marked(a, "pc"))
    }

    /** Faux arrêt : les compteurs affichés ne font que se vider, comme après un vrai arrêt, même si la prise continue de produire des morceaux. */
    @Test fun countersNeverBetrayTheHiddenRecording() {
        RecorderState.pending.value = 5; RecorderState.uploaded.value = 40; RecorderState.error.value = null; RecorderState.beginDecoy()
        val shown = listOf(5 to 40, 6 to 41, 3 to 45, 4 to 50, 0 to 60, 2 to 61).map { (p, u) -> RecorderState.shown(p, u, "Encodeur vidéo repris par le téléphone").let { Triple(it.pending, it.uploaded, it.error) } }
        assertEquals(listOf(5, 5, 3, 3, 1, 1), shown.map { it.first }); assertEquals(listOf(40, 40, 42, 42, 44, 44), shown.map { it.second }); assertTrue(shown.all { it.third == null })
        RecorderState.resumeFromDecoy(); assertEquals(2, RecorderState.shown(2, 61, null).pending)
    }
}
