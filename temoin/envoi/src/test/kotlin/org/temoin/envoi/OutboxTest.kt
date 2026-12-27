package org.temoin.envoi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import java.io.File

/** Dans quel ordre les fichiers partent, et ce qui se passe quand l'un d'eux échoue. */
class OutboxTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1_000_000L
    private var mobile = false
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) = Unit
    }
    private fun allowed() = if (mobile) Allowed.LIGHT_ONLY else Allowed.ALL
    private val outbox by lazy { Outbox(tmp.root, "pc", journal, ::allowed) { clock } }

    private inner class Film(name: String) {
        val dir = File(tmp.root, name).apply { File(this, Names.PIECES_DIR).mkdirs() }
        val list = Manifest.begin(dir, "Témoin", journal) { clock }
        private var n = 0
        fun piece(): Film {
            val f = File(dir, "${Names.PIECES_DIR}/${Names.piece(++n)}").apply { writeBytes(ByteArray(100)) }
            list.add(f, (n - 1) * 2_000_000L, 2_000_000L)
            return this
        }
    }

    private val live = "2026-12-25_10-00-00_abcdefgh"
    private val list = Manifest.NAME
    private fun seg(n: Int) = Names.piece(n)
    private fun follow(pieces: Int) = Film(live).also { f ->
        repeat(pieces) { f.piece() }
        outbox.follow(f.dir, f.list)
    }

    /** Prend le prochain envoi et lui donne [answer] ; renvoie son nom. */
    private fun step(answer: Answer = Answer.Kept): String? = outbox.next()?.let { p ->
        outbox.answered(p, answer)
        p.name.removePrefix("${Names.PIECES_DIR}/")
    }

    @Test fun theListThenThePiecesInOrder() {
        val f = follow(2)
        assertEquals(listOf(list, seg(1), seg(2), null), List(4) { step() })
        f.piece()
        assertEquals("liste envoyée il y a un instant : elle attend", seg(3), step())
        assertNull(step())
        clock += 4_000
        assertEquals(list, step())
        assertNull("rien de neuf", step())
        f.list.finish()
        assertEquals("la fin part aussitôt", list, step())
        assertTrue(Receipts.whole(f.dir))
        assertNull(step())
    }

    /** « À l'abri » n'est jamais affiché avant la confirmation, ni au-delà d'un trou. */
    @Test fun safeStopsAtTheFirstGap() {
        follow(3)
        step()
        assertEquals(live to 0L, outbox.safe())
        step(Answer.Refused(400)) // le premier morceau
        assertEquals(seg(2), step())
        assertEquals(seg(3), step())
        assertEquals("rien n'est à l'abri depuis le début", live to 0L, outbox.safe())
        clock += 60_000
        while (step() != null) Unit
        assertEquals(live to 6_000_000L, outbox.safe())
    }

    /** Un fichier en échec laisse passer les autres, mais l'ordre normal revient après une coupure. */
    @Test fun afterAnOutageTheNormalOrderComesBack() {
        follow(4)
        val cut = Answer.Silent("coupure")
        assertEquals(listOf(list, seg(1), seg(2)), List(3) { step(cut) })
        assertEquals("celui-ci passe : c'était le réseau", seg(3), step())
        assertEquals(listOf(list, seg(1), seg(2), seg(4)), List(4) { step() })
    }

    /** Une liste trop lourde pour ce réseau ne bloque pas la vidéo. */
    @Test fun aFailingListDoesNotHoldTheVideo() {
        follow(2)
        assertEquals(list, step(Answer.Silent("trop lourde")))
        assertEquals(listOf(seg(1), seg(2)), List(2) { step() })
        assertEquals("seule à attendre : elle repart", list, step())
    }

    /** Liste réécrite pendant l'envoi : celle qui part est celle du départ, entière. */
    @Test fun aListRewrittenWhileSendingStaysWhole() {
        val f = follow(1)
        val parcel = outbox.next()!!
        val before = f.list.bytes().size.toLong()
        f.piece().piece()
        assertEquals(before, parcel.content.size)
        outbox.answered(parcel, Answer.Kept)
        clock += 4_000
        assertEquals("la nouvelle reste à envoyer", list, step())
    }

    @Test fun afterTheLiveTakeTheMostRecentGoesFirst() {
        for (day in listOf("22", "24", "23")) Film("2026-12-${day}_10-00-00_abcdefgh").piece().list.finish()
        follow(1).list.finish()
        val order = generateSequence { outbox.next()?.also { outbox.answered(it, Answer.Kept) } }.map { it.take }
        assertEquals(listOf("25", "24", "23", "22"), order.map { it.substring(8, 10) }.distinct().toList())
    }

    /** Une prise coupée net n'est pas envoyée tant que sa liste n'a pas été refermée. */
    @Test fun anInterruptedTakeWaitsForItsList() {
        val f = Film(live).piece()
        assertNull(outbox.next())
        Manifest.close(f.dir, "Témoin", journal, { clock }) { 0 }
        assertEquals(listOf(list, seg(1), null), List(3) { step() })
    }

    /** Vidéo faite sans ordinateur : ses morceaux n'existent plus, sa liste seule ne servirait à rien. */
    @Test fun aTakeKeptOnThePhoneOnlySendsNothing() {
        val f = Film(live).piece()
        f.list.finish()
        File(f.dir, Names.PIECES_DIR).deleteRecursively()
        assertNull(outbox.next())
        assertFalse(Receipts.whole(f.dir))
    }

    /** Une liste abîmée ne bloque que sa propre prise. */
    @Test fun aDamagedListOnlyBlocksItsOwnTake() {
        val broken = Film("2026-12-24_10-00-00_abcdefgh").piece()
        File(broken.dir, list).writeText("{\"finishedAtMs\":1,\"segments\":[{}]}")
        Film("2026-12-23_10-00-00_abcdefgh").piece().list.finish()
        assertEquals("2026-12-23_10-00-00_abcdefgh", outbox.next()!!.take)
    }

    /** Un ordinateur remplacé reçoit tout depuis le début. */
    @Test fun aReplacedComputerReceivesEverything() {
        follow(1).list.finish()
        assertEquals(listOf(list, seg(1), null), List(3) { step() })
        val other = Outbox(tmp.root, "autre", journal, ::allowed) { clock }
        assertEquals(list, other.next()!!.name)
    }
}
