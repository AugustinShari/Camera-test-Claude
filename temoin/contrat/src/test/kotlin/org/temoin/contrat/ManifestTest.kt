package org.temoin.contrat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class ManifestTest {
    @get:Rule val tmp = TemporaryFolder()
    private val notes = ArrayList<String>()
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) { notes += "$topic : $text" }
    }
    private var clock = 1_000_000L
    private val take get() = File(tmp.root, "2026-12-25_10-00-00_abcdefgh")
    private fun piece(n: Int, size: Int = 1000) = File(take, "${Names.PIECES_DIR}/${Names.piece(n)}").apply {
        parentFile!!.mkdirs()
        writeBytes(ByteArray(size) { (it * n).toByte() })
    }
    private fun begin() = Manifest.begin(take.apply { mkdirs() }, "Témoin essai", journal) { clock }
    private fun Manifest.json() = JSONObject(bytes().decodeToString())
    private fun Manifest.list(n: Int) {
        add(piece(n), (n - 1) * 2_000_000L, 2_000_000L)
        clock += 2_000
    }

    private fun sha(vararg parts: ByteArray) = MessageDigest.getInstance("SHA-256").run {
        parts.forEach(::update)
        digest()
    }

    /** Chaque empreinte dépend de toutes les précédentes. */
    @Test fun everyFingerprintDependsOnAllPrevious() {
        val m = begin()
        (1..3).forEach { m.list(it) }
        var chain = ByteArray(32)
        val pieces = m.json().getJSONArray("segments")
        for (i in 0 until 3) {
            val own = sha(piece(i + 1).readBytes())
            chain = sha(chain, own)
            assertEquals("morceaux/${Names.piece(i + 1)}", pieces.getJSONObject(i).getString("file"))
            assertEquals(hex(own), pieces.getJSONObject(i).getString("sha256"))
            assertEquals(hex(chain), pieces.getJSONObject(i).getString("chain"))
        }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Les autres vidéos de la prise sont annoncées dès le premier morceau. */
    @Test fun otherVideosAreAnnouncedFromTheFirstPiece() {
        assertEquals(0, begin().json().getJSONArray("tracks").length()) // aucune, et c'est dit
        val light = File(take, Names.LIGHT_DIR).apply { mkdirs() }
        val m = begin().apply { list(1) }
        assertEquals("[\"light\"]", m.json().getJSONArray("tracks").toString())
        m.finish()
        light.deleteRecursively()
        val later = Manifest.read(take, journal)!!.json().getJSONArray("tracks")
        assertEquals("dite pour toujours, même effacée du téléphone", "[\"light\"]", later.toString())
    }

    /** La copie légère porte le nom de sa prise, et ses morceaux sont à côté de sa liste. */
    @Test fun theLightCopyHasItsOwnList() {
        val light = File(take, Names.LIGHT_DIR).apply { mkdirs() }
        val m = Manifest.begin(light, "Témoin essai", journal) { clock }
        val one = File(light, Names.piece(1)).apply { writeBytes(ByteArray(10)) }
        m.add(one, 0, 2_000_000L)
        File(light, Names.piece(2)).writeBytes(ByteArray(10))
        Manifest.close(light, "Témoin", journal, { clock }) { 1_000_000 } // éteint avant la fin
        val j = Manifest.read(light, journal)!!.json()
        assertEquals(take.name, j.getString("session"))
        assertEquals("light", j.getString("variant"))
        assertEquals(Names.piece(2), j.getJSONArray("segments").getJSONObject(1).getString("file"))
        assertTrue(!j.has("tracks"))
    }

    /** Téléphone éteint d'un coup, rien de ce qui était inscrit n'est oublié. */
    @Test fun aSuddenPowerOffForgetsNothingListed() {
        val m = begin()
        (1..3).forEach { m.list(it) }
        val before = m.json().getJSONArray("segments")
        File(take, Manifest.NAME).delete() // pas encore réécrite : seul le carnet sait
        piece(4)
        Manifest.close(take, "Témoin suivant", journal, { clock }) { 1_500_000 }
        val after = Manifest.read(take, journal)!!
        assertEquals(4, after.pieces().size)
        assertEquals(6_000_000L, after.pieces()[3].startUs)
        // L'ordinateur n'accepte la suite que si le début est resté exactement le même.
        for (i in 0 until 3) {
            assertTrue(before.getJSONObject(i).similar(after.json().getJSONArray("segments").getJSONObject(i)))
        }
        assertTrue(after.json().getBoolean("interrupted"))
    }

    /** Un carnet coupé au milieu d'une ligne se relit. */
    @Test fun aNotebookCutMidLineIsStillRead() {
        val m = begin()
        (1..2).forEach { m.list(it) }
        val notebook = File(take, ".manifest.json.carnet")
        notebook.appendText("{\"file\":\"morceaux/seg_0000")
        Manifest.close(take, "Témoin", journal, { clock }) { 0 }
        assertEquals(2, Manifest.read(take, journal)!!.pieces().size)
        assertFalse(notebook.exists())
    }

    /** Un morceau illisible est laissé de côté, et c'est noté. */
    @Test fun anUnreadablePieceIsLeftOutAndNoted() {
        begin().list(1)
        piece(2)
        Manifest.close(take, "Témoin", journal, { clock }) { 0 }
        assertEquals(1, Manifest.read(take, journal)!!.pieces().size)
        assertTrue(notes.any { "seg_000002.mp4 illisible" in it })
    }

    /** Une liste finie ne change plus. */
    @Test fun aFinishedListNeverChanges() {
        val m = begin().apply { list(1) }
        assertNull("pas encore finie", Manifest.read(take, journal))
        m.finish()
        val sent = m.bytes()
        Manifest.close(take, "Témoin", journal, { clock + 5_000 }) { 2_000_000 }
        assertEquals(sent.decodeToString(), Manifest.read(take, journal)!!.bytes().decodeToString())
        assertFalse(m.json().has("interrupted"))
    }

    /** La liste n'est pas réécrite à chaque morceau quand elle a grossi. */
    @Test fun aLongListIsNotRewrittenForEveryPiece() {
        val m = begin()
        repeat(500) { m.list(it + 1) }
        val file = File(take, Manifest.NAME)
        val size = file.length()
        assertTrue("une liste de plus de 100 ko", size > 100_000)
        clock -= 1_990 // le morceau suivant arrive trop tôt
        m.list(501)
        assertEquals(size, file.length())
        assertNotNull(m.pieces().find { it.name == Names.piece(501) })
        m.finish()
        assertEquals(501, Manifest.read(take, journal)!!.pieces().size)
    }
}
