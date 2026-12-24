package org.temoin.contrat

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.util.Locale

class NamesTest {
    private val before = Locale.getDefault()
    @After fun restore() = Locale.setDefault(before)

    /** Piège déjà payé : un téléphone réglé en arabe n'envoyait rien. */
    @Test fun namesKeepWesternDigitsOnAnArabicPhone() {
        Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
        assertEquals("seg_000012.mp4", Names.piece(12))
        assertTrue(Names.take(LocalDateTime.of(2026, 12, 24, 15, 4, 5)).startsWith("2026-12-24_15-04-05_"))
    }

    @Test fun aTakeNameGivesItsDateBack() {
        val at = LocalDateTime.of(2026, 12, 24, 15, 4, 5)
        assertEquals(at, Names.dateOf(Names.take(at)))
    }

    @Test fun otherNamesAreNotTakes() {
        listOf("", "..", "photos", "2026-13-40_15-04-05_abcdefgh", "2026-12-24_15-04-05").forEach {
            assertNull(it, Names.dateOf(it))
        }
        assertFalse(Names.isPiece("seg_000001.mp4.part"))
        assertTrue(Names.isPiece(Names.piece(1)))
    }

    @Test fun twoTakesInTheSameSecondDiffer() {
        val at = LocalDateTime.of(2026, 12, 24, 15, 4, 5)
        assertTrue(Names.take(at) != Names.take(at))
    }
}
