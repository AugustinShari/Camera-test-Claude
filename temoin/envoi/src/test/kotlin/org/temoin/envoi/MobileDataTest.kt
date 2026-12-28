package org.temoin.envoi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import java.io.File

/** Ce qui part en 4G ou 5G, au choix de la personne (décision D17). */
class MobileDataTest : Filming() {
    /** Choix « puis haute qualité » (D17) : elle a tout le réseau pendant la prise, la suite part après. */
    @Test fun onMobileDataTheFullQualityCanFollowTheTake() {
        allowed = Allowed.LIGHT_FIRST
        film(0..3)
        follow()
        assertEquals("pendant la prise, elle seule", "h l L1 L2", sent())
        film(4..5)
        finish()
        assertEquals("la prise finie, tout part, sans Wi-Fi", "h l L3 h H1 H2 H3", sent())
        assertEquals("à l'abri en copie légère d'abord", 1, last[Arrival.LIGHT])
        assertEquals(1, last[Arrival.WHOLE])
    }

    /** Une prise faite avant de changer d'avis : la haute qualité qui attendait le Wi-Fi part aussitôt. */
    @Test fun changingOnesMindFreesWhatWaited() {
        mobile = true
        film(0..3)
        finish()
        assertEquals("h l L1 L2 h", sent())
        assertEquals("", sent())
        allowed = Allowed.LIGHT_FIRST
        assertEquals("H1 H2", sent())
        assertTrue(Receipts.whole(dir))
    }

    private fun another(name: String, small: Boolean): File {
        val d = File(tmp.root, name).apply { File(this, Names.PIECES_DIR).mkdirs() }
        val folders = if (small) listOf(File(d, Names.LIGHT_DIR).apply { mkdirs() }, d) else listOf(d)
        for (folder in folders) {
            val m = Manifest.begin(folder, "Témoin", journal) { clock }
            val pieces = if (folder == d) File(d, Names.PIECES_DIR) else folder
            m.add(File(pieces, Names.piece(1)).apply { writeBytes(ByteArray(10)) }, 0, 2_000_000L)
            m.finish()
        }
        return d
    }

    private fun Parcel.short() =
        "${if (take == this@MobileDataTest.take) "ici" else "autre"} ${if (heavy) "H" else "l"}"

    private fun order(): List<String> = generateSequence {
        outbox.next()?.also { outbox.answered(it, Answer.Kept) }?.short()
    }.toList()

    /** Deux prises attendent, choix « sans attendre le Wi-Fi » : d'abord ce qui n'est nulle part ailleurs. */
    @Test fun nothingAlreadySafePassesBeforeWhatIsNot() {
        film(0..1)
        finish()
        another("2026-12-26_09-00-00_bcdfghjk", small = true)
        allowed = Allowed.LIGHT_FIRST
        val sent = order()
        assertEquals("toute copie légère avant toute haute qualité : $sent", 2, sent.count { it.endsWith("H") })
        assertEquals(listOf("ici H", "autre H"), sent.takeLast(2))
    }

    /** Copie légère arrêtée en route, prise finie : la fin, nulle part ailleurs, passe avant le début. */
    @Test fun whatTheLightCopyMissesPassesFirst() {
        allowed = Allowed.LIGHT_FIRST
        film(0..3)
        light.finish()
        film(4..7, small = false)
        finish()
        assertEquals("h l L1 L2 h H3 H4 H1 H2", sent())
    }

    /** Filmée en « haute qualité seulement », puis « en Wi-Fi » choisi : plus rien ne part sur le forfait. */
    @Test fun aTakeWithoutALightCopyWaitsIfThePersonSaysSo() {
        val d = another("2026-12-26_09-00-00_bcdfghjk", small = false)
        allowed = Allowed.LIGHT_ONLY
        assertEquals(null, outbox.next())
        allowed = Allowed.LIGHT_FIRST
        assertEquals(listOf("autre l", "autre H"), order())
        assertTrue(Receipts.whole(d))
    }

    /** « Haute qualité seulement » : une copie légère déjà faite ne coûte pas de données en plus. */
    @Test fun onlyTheFullQualityMeansOnlyIt() {
        film(0..3)
        finish()
        allowed = Allowed.HIGH_ONLY
        assertEquals("h H1 H2", sent())
        assertTrue(Receipts.whole(dir))
    }

    /**
     * « Renvoyer » part d'un bloc, et repart de zéro s'il est coupé : en données mobiles il pourrait ne jamais finir,
     * et user le forfait à chaque essai. Quel que soit le choix, il attend le Wi-Fi.
     */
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
        for (no in Allowed.entries - Allowed.ALL) {
            allowed = no
            assertEquals("$no", null, outbox.next())
        }
        allowed = Allowed.ALL
        assertEquals(Manifest.NAME, outbox.next()?.name)
    }
}
