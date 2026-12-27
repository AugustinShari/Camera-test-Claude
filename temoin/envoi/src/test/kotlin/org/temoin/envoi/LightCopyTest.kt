package org.temoin.envoi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import java.io.File

/** La copie légère d'abord ; sur les données mobiles, la haute qualité attend le Wi-Fi (étape 4). */
class LightCopyTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1_000_000L
    private var allowed = Allowed.ALL
    /** Dans la rue, avec le choix d'origine : la haute qualité attend le Wi-Fi. */
    private var mobile
        get() = allowed != Allowed.ALL
        set(on) { allowed = if (on) Allowed.LIGHT_ONLY else Allowed.ALL }
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) = Unit
    }
    private val outbox by lazy { Outbox(tmp.root, "pc", journal, { allowed }) { clock } }
    private val take = "2026-12-26_10-00-00_abcdefgh"
    private val dir by lazy { File(tmp.root, take) }
    private val lightDir by lazy { File(dir, Names.LIGHT_DIR).apply { mkdirs() } }
    private val light by lazy { Manifest.begin(lightDir, "Témoin", journal) { clock } }
    private val high by lazy {
        File(dir, Names.PIECES_DIR).mkdirs()
        light
        Manifest.begin(dir, "Témoin", journal) { clock }
    }
    private val last = Arrival.entries.associateWith { 0 }.toMutableMap()

    /** Filme ces secondes, par morceaux de deux, dans les listes choisies. */
    private fun film(seconds: IntRange, full: Boolean = true, small: Boolean = true) {
        for (s in seconds step 2) {
            fun add(list: Manifest, folder: File) {
                val f = File(folder, Names.piece(list.pieces().size + 1)).apply { writeBytes(ByteArray(100)) }
                list.add(f, s * 1_000_000L, 1_967_000L)
            }
            if (small) add(light, lightDir)
            if (full) add(high, File(dir, Names.PIECES_DIR))
        }
    }

    /** Tout ce qui part maintenant : « L1 » copie légère, « H1 » haute qualité, « l » et « h » leurs listes. */
    private fun sent(most: Int = 100): String = generateSequence {
        outbox.next()?.let { p ->
            outbox.answered(p, Answer.Kept).let { last[it] = last.getValue(it) + 1 }
            val number = p.name.filter(Char::isDigit).trimStart('0').removeSuffix("4")
            val list = p.name.endsWith(Manifest.NAME)
            val small = p.name.startsWith(Names.LIGHT_DIR)
            if (list) (if (small) "l" else "h") else (if (small) "L" else "H") + number
        }
    }.take(most).joinToString(" ")

    private fun safe() = outbox.safe()!!.second / 1000
    private fun follow() = outbox.follow(dir, high, light)
    private fun finish() {
        light.finish()
        high.finish()
    }

    /** En bon Wi-Fi, coupé net, l'ordinateur a la haute qualité jusqu'au bout. En retard, la copie légère la double. */
    @Test fun theFullQualityLeadsAsLongAsItKeepsUp() {
        film(0..3)
        follow()
        assertEquals("h H1 H2 l L1 L2", sent())
        film(4..9)
        assertEquals("trois morceaux de retard", "L3 L4 L5 H3 H4 H5", sent())
        film(10..11)
        finish()
        assertEquals("la fin s'annonce après la copie légère", "H6 l L6 h", sent())
        assertEquals(1, last[Arrival.WHOLE])
        assertTrue(Receipts.whole(dir))
    }

    /** Dans la rue : à l'abri en copie légère pendant la prise, puis la haute qualité au retour du Wi-Fi. */
    @Test fun onMobileDataTheFullQualityWaitsForWifi() {
        mobile = true
        film(0..3)
        follow()
        assertEquals("h l L1 L2", sent())
        assertEquals(3_967L, safe())
        film(4..5)
        finish()
        assertEquals("l L3 h", sent())
        assertEquals(5_967L, safe())
        assertEquals(1, last[Arrival.LIGHT])
        assertTrue(Receipts.light(dir, "pc"))
        assertFalse("la haute qualité n'est pas arrivée", Receipts.whole(dir))
        assertEquals("rien d'autre en données mobiles", "", sent())
        mobile = false
        assertEquals("H1 H2 H3", sent())
        assertEquals(1, last[Arrival.WHOLE])
    }

    /** Choix « puis haute qualité » (D17) : la copie légère a tout le réseau pendant la prise, la suite part après. */
    @Test fun onMobileDataTheFullQualityCanFollowTheTake() {
        allowed = Allowed.LIGHT_FIRST
        film(0..3)
        follow()
        assertEquals("pendant la prise, elle seule", "h l L1 L2", sent())
        film(4..5)
        finish()
        assertEquals("la prise finie, tout part, sans Wi-Fi", "l L3 h H1 H2 H3", sent())
        assertEquals("à l'abri en copie légère d'abord", 1, last[Arrival.LIGHT])
        assertEquals(1, last[Arrival.WHOLE])
    }

    /** Une prise faite avant de changer d'avis : la haute qualité qui attendait le Wi-Fi part aussitôt. */
    @Test fun changingOnesMindFreesWhatWaited() {
        mobile = true
        film(0..3)
        finish()
        assertEquals("l L1 L2 h", sent())
        assertEquals("", sent())
        allowed = Allowed.LIGHT_FIRST
        assertEquals("H1 H2", sent())
        assertTrue(Receipts.whole(dir))
    }

    /** Copie légère arrêtée en route : ce qu'elle ne montre pas part en haute qualité, même en données mobiles. */
    @Test fun whatTheLightCopyMissesIsSentAnyway() {
        mobile = true
        film(0..3)
        follow()
        light.finish()
        film(4..7, small = false)
        assertEquals("h l L1 L2 H3 H4", sent())
        assertEquals(7_967L, safe())
        high.finish()
        assertEquals("h", sent())
        assertEquals("à l'abri, en deux qualités", 1, last[Arrival.LIGHT])
        mobile = false
        assertEquals("H1 H2", sent())
        assertEquals(1, last[Arrival.WHOLE])
    }

    /** Aucune copie légère possible sur ce téléphone : tout part en haute qualité, sans attendre. */
    @Test fun withoutALightCopyNothingWaits() {
        mobile = true
        high
        light.finish()
        film(0..3, small = false)
        follow()
        assertEquals("h H1 H2", sent())
        film(4..4, small = false)
        high.finish()
        assertEquals("h", sent(1))
        assertEquals("aucune copie légère : rien à en dire", 0, last[Arrival.LIGHT])
        assertEquals("H3", sent())
        assertEquals(1, last[Arrival.WHOLE])
    }

    /** « À l'abri » s'arrête au premier passage qui n'est arrivé dans aucune des deux qualités. */
    @Test fun safeNeverJumpsOverAHole() {
        mobile = true
        film(0..1)
        film(2..3, small = false) // la copie légère a perdu ce morceau
        film(4..5)
        follow()
        assertEquals("h l L1 L2 H2", sent())
        assertEquals("le passage perdu est parti aussitôt, en haute qualité", 5_967L, safe())
    }

    /** Petit encodeur muet, ou bloqué : au-delà de six secondes de retard, la haute qualité part sans lui. */
    @Test fun aSilentLightCopyDoesNotHoldTheVideo() {
        mobile = true
        high
        film(0..5, small = false)
        follow()
        assertEquals("elle peut encore arriver", "h", sent())
        film(6..9, small = false)
        assertEquals("H1 H2", sent())
        assertEquals(3_967L, safe())
    }

    /** Fin de prise très courte, sans copie légère : elle ne reste pas en arrière. */
    @Test fun aVeryShortLastPieceIsNotForgotten() {
        mobile = true
        high
        light.finish()
        film(0..1, small = false)
        val f = File(dir, "${Names.PIECES_DIR}/${Names.piece(2)}").apply { writeBytes(ByteArray(10)) }
        high.add(f, 2_000_000L, 400_000L)
        high.finish()
        follow()
        assertEquals("h H1 H2", sent())
        assertEquals(1, last[Arrival.WHOLE])
    }

    /** Copie légère gardée par un ancien ordinateur : le nouveau n'a encore rien. */
    @Test fun aNewComputerDoesNotInheritTheLightCopy() {
        mobile = true
        film(0..1)
        finish()
        sent()
        assertTrue(Receipts.light(dir, "pc"))
        assertFalse(Receipts.light(dir, "autre"))
    }

    /** Caméra perdue dix secondes : rien n'a été filmé, donc rien ne manque. */
    @Test fun aPauseOfTheCameraIsNotAHole() {
        mobile = true
        film(0..1)
        film(12..13)
        follow()
        sent()
        assertEquals(13_967L, safe())
    }

    /** Le Wi-Fi revient pile pendant la recherche : la prise n'est pas oubliée (vu sur Android 17 virtuel). */
    @Test fun wifiComingBackDuringTheSearchForgetsNothing() {
        for (turn in 1..6) {
            val name = "2026-12-26_10-00-0${turn}_abcdefgh"
            val d = File(tmp.root, name).apply { File(this, Names.PIECES_DIR).mkdirs() }
            val small = File(d, Names.LIGHT_DIR).apply { mkdirs() }
            for (folder in listOf(small, d)) {
                val m = Manifest.begin(folder, "Témoin", journal) { clock }
                val pieces = if (folder == d) File(d, Names.PIECES_DIR) else folder
                m.add(File(pieces, Names.piece(1)).apply { writeBytes(ByteArray(10)) }, 0, 2_000_000L)
                m.finish()
            }
            var asked = 0
            var flips = Int.MAX_VALUE
            val box = Outbox(tmp.root, "pc", journal, {
                if (++asked <= flips) Allowed.LIGHT_ONLY else Allowed.ALL
            }) { clock }
            repeat(3) { box.answered(box.next()!!, Answer.Kept) }
            asked = 0
            flips = turn // compté pour les premières questions, gratuit ensuite
            val left = (1..10).firstNotNullOfOrNull { box.next() }
            assertEquals("$turn", "${Names.PIECES_DIR}/${Names.piece(1)}", left?.name)
            d.deleteRecursively()
        }
    }

    /** Application relancée en données mobiles, puis Wi-Fi : la haute qualité n'a pas été oubliée. */
    @Test fun afterARestartTheFullQualityStillWaits() {
        mobile = true
        film(0..3)
        finish()
        assertEquals("l L1 L2 h", sent())
        val later = Outbox(tmp.root, "pc", journal, { allowed }) { clock }
        assertEquals(null, later.next())
        assertEquals(null, later.next())
        mobile = false
        assertEquals("${Names.PIECES_DIR}/${Names.piece(1)}", later.next()?.name)
    }

    /** Supprimée de l'ordinateur alors qu'il n'avait que la copie légère : « à l'abri » s'efface, et elle repart. */
    @Test fun aLightCopyDeletedThereIsSentAgainByItself() {
        mobile = true
        film(0..3)
        finish()
        assertEquals("l L1 L2 h", sent())
        assertEquals(listOf(take), outbox.arrivedHere())
        assertFalse("pas une vidéo entière à renvoyer par la personne", outbox.gone(take))
        assertFalse(Receipts.light(dir, "pc"))
        assertEquals("l L1 L2 h", sent())
    }

    /** Trois heures filmées dehors : chercher ce qui peut partir ne coûte presque rien, donc pas de batterie. */
    @Test fun aVeryLongTakeCostsNothingWhileItWaits() {
        mobile = true
        film(0..10_799)
        finish()
        while (outbox.next()?.also { outbox.answered(it, Answer.Kept) } != null) Unit
        val began = System.nanoTime()
        repeat(10) { assertEquals(null, outbox.next()) }
        val ms = (System.nanoTime() - began) / 10_000_000
        assertTrue("$ms ms par recherche", ms < 500)
    }

    /** « Renvoyer » pèse autant que la vidéo entière : en données mobiles, seulement si la personne l'a choisi. */
    @Test fun sendingAgainWaitsForWifi() {
        film(0..1)
        finish()
        sent()
        File(dir, Names.PIECES_DIR).deleteRecursively()
        lightDir.deleteRecursively()
        File(dir, Names.video(take)).writeBytes(ByteArray(10))
        mobile = true
        assertTrue(outbox.again(take, "Témoin"))
        assertEquals(null, outbox.next())
        for (free in listOf(Allowed.LIGHT_FIRST, Allowed.ALL)) {
            allowed = free
            assertEquals("$free", Manifest.NAME, outbox.next()?.name)
        }
    }
}
