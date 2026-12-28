package org.temoin.envoi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import java.io.File

/** La copie légère d'abord ; sur les données mobiles, la haute qualité attend le Wi-Fi (étape 4). */
class LightCopyTest : Filming() {
    /** En bon Wi-Fi, coupé net, l'ordinateur a la haute qualité jusqu'au bout. En retard, la copie légère la double. */
    @Test fun theFullQualityLeadsAsLongAsItKeepsUp() {
        film(0..3)
        follow()
        assertEquals("h H1 H2 l L1 L2", sent())
        film(4..9)
        assertEquals("trois morceaux de retard", "L3 L4 L5 H3 H4 H5", sent())
        film(10..11)
        finish()
        assertEquals("la haute qualité s'annonce, et sa fin après la copie légère", "h H6 l L6 h", sent())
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
        assertEquals("h l L3 h", sent())
        assertEquals(5_967L, safe())
        assertEquals(1, last[Arrival.LIGHT])
        assertTrue(Receipts.light(dir, "pc"))
        assertFalse("la haute qualité n'est pas arrivée", Receipts.whole(dir))
        assertEquals("rien d'autre en données mobiles", "", sent())
        mobile = false
        assertEquals("H1 H2 H3", sent())
        assertEquals(1, last[Arrival.WHOLE])
    }

    /** Filmée sans réseau : la haute qualité s'annonce avant la copie légère, sans se dire finie, puis après elle. */
    @Test fun aTakeSentAfterwardsAnnouncesItsFullQualityFirst() {
        film(0..5)
        finish()
        val first = outbox.next()!!
        assertEquals(Manifest.NAME, first.name)
        val sent = okio.Buffer().also { first.content.counted {}.writeTo(it) }.readUtf8()
        assertFalse("elle ne se dit pas finie", "finishedAtMs" in sent)
        assertTrue(Names.piece(3) in sent)
        assertEquals("h l L1 L2 L3 h H1 H2 H3", sent())
        assertEquals("dite une seule fois", "", sent())
    }

    /** Première liste ratée : rien ne la double, sinon l'ordinateur, coupé juste après, se méfierait de la suite. */
    @Test fun nothingPassesTheFirstList() {
        mobile = true
        film(0..3)
        follow()
        repeat(3) {
            val list = outbox.next()!!
            assertEquals(Manifest.NAME, list.name)
            outbox.answered(list, Answer.Silent("coupé"))
        }
        assertEquals("h l L1 L2", sent())
    }

    /** Liste refusée par l'ordinateur : la copie légère part quand même. */
    @Test fun aRefusedListHoldsNobody() {
        mobile = true
        film(0..3)
        follow()
        outbox.answered(outbox.next()!!, Answer.Refused(403))
        assertEquals("l L1 L2", sent())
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
            repeat(4) { box.answered(box.next()!!, Answer.Kept) }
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
        assertEquals("h l L1 L2 h", sent())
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
        assertEquals("h l L1 L2 h", sent())
        assertEquals(listOf(take), outbox.arrivedHere())
        assertFalse("pas une vidéo entière à renvoyer par la personne", outbox.gone(take))
        assertFalse(Receipts.light(dir, "pc"))
        assertEquals("h l L1 L2 h", sent())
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
}
