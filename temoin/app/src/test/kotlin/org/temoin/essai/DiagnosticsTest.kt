package org.temoin.essai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.temoin.essai.diagnostic.Diagnostics
import java.io.File
import java.time.LocalDateTime

class DiagnosticsTest {
    @get:Rule val folder = TemporaryFolder()
    private var clock = LocalDateTime.of(2026, 12, 24, 15, 0, 0)
    private val d by lazy { Diagnostics(folder.root) { clock } }
    private fun text() = d.run { flush(); files().first().readText() }

    /** Cahier des charges, section 6 : « Jamais dedans ». */
    @Test fun nothingPersonalEverReachesTheFile() {
        d.begin(null, listOf("essai"))
        val secrets = listOf(
            "192.168.1.20", "https://mon-pc.tail1.ts.net:8443/dossier", "fe80:0:0:0:1c2:3dff:fe4a:5b6c",
            "a4:83:e7:12:34:56", "personne@exemple.fr", "48.858370, 2.294481", "06 12 34 56 78", "+33 6 12 34 56 78",
            "0612345678", "ssid=MaisonDupont", "password: hunter2",
            "Unable to resolve host \"mon-pc.tail1.ts.net\"", "pc-salon.local")
        secrets.forEach { d.note("essai", "avant $it après", IllegalStateException("échec vers $it")) }
        val written = text()
        listOf(
            "192.168", "mon-pc", "fe80", "a4:83", "personne", "48.85", "2.294", "12 34 56", "0612", "Dupont", "hunter2",
            "pc-salon",
        ).forEach { assertFalse("« $it » est dans le diagnostic", it in written) }
        assertEquals(secrets.size, Regex("avant .* après").findAll(written).count())
    }

    @Test fun usefulFiguresAreKept() {
        val useful = "2026-12-24_15-00-00_abcdefgh, 1920x1080, à 50000000123 µs, 1048576 octets, 37.5 °C, 15:04:05"
        d.begin(null, emptyList())
        d.note("essai", useful)
        assertTrue(useful in text())
    }

    @Test fun errorsAreCompleteAndTimed() {
        d.begin("2026-12-24_15-00-00_abcdefgh", listOf("Galaxy"))
        clock = clock.plusSeconds(3).plusNanos(250_000_000)
        d.note("caméra", "refusée", IllegalStateException("occupée"))
        val written = text()
        assertTrue(written, "15:00:03.250 | +3.250 s | caméra | refusée" in written)
        assertTrue("IllegalStateException: occupée" in written && "at org.temoin.essai.DiagnosticsTest" in written)
    }

    @Test fun theLastTwentyAreKept() {
        repeat(25) {
            clock = clock.plusMinutes(1)
            d.begin(null, emptyList())
            d.flush()
            d.files().first().setLastModified(1_000_000L + it * 10_000L)
        }
        d.begin(null, emptyList())
        d.flush()
        assertEquals(20, d.files().size)
    }

    /** Cahier des charges, section 6 : « chacun peut le couper ». Ce qui était écrit part aussi. */
    @Test fun onceCutNothingIsWrittenAndNothingIsLeft() {
        d.begin(null, emptyList())
        d.note("essai", "avant")
        d.keep(false)
        d.note("essai", "après")
        d.begin("2026-12-24_15-00-00_abcdefgh", listOf("Galaxy"))
        d.noteEnd("arrêt")
        d.flush()
        assertEquals(emptyList<File>(), d.files())
        val next = Diagnostics(folder.root) { clock.plusHours(1) }
        assertFalse("il le reste, Témoin rouvert", next.on.value)
        next.begin(null, emptyList())
        next.keep(true)
        next.begin(null, emptyList())
        next.note("essai", "de nouveau")
        next.flush()
        assertTrue("de nouveau" in next.files().single().readText())
        assertTrue(Diagnostics(folder.root).on.value)
    }

    @Test fun theReasonOfACrashGoesToThePreviousFile() {
        d.begin("2026-12-24_15-00-00_abcdefgh", emptyList())
        d.flush()
        val next = Diagnostics(folder.root) { clock.plusHours(1) }
        next.noteEnd("arrêt : mémoire insuffisante")
        next.begin(null, emptyList())
        next.flush()
        assertTrue("mémoire insuffisante" in next.of("2026-12-24_15-00-00_abcdefgh")!!.readText())
        assertTrue("mémoire insuffisante" in next.bundle(folder.newFolder("partage")).readText())
    }
}
