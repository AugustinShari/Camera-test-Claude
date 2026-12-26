package org.temoin.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.temoin.contrat.Journal
import java.io.File

class CutTest {
    private val two = 2_000_000L

    @Test fun cutsFallOnRoundTimesWithoutDrift() {
        assertEquals(1_900_000L, SegmentMuxer.cutAfter(0, two))
        assertEquals(3_900_000L, SegmentMuxer.cutAfter(2_033_000, two)) // image clé en retard : pas de dérive
        assertEquals(3_900_000L, SegmentMuxer.cutAfter(1_967_000, two)) // en avance
        assertEquals(601_900_000L, SegmentMuxer.cutAfter(600_010_000, two))
    }

    /** Un encodeur ne donne qu'une image clé, arrivée avant le son : sans autre demande, rien ne s'ouvrirait. */
    @Test fun aKeyImageIsAskedForUntilTheFirstPieceOpens() {
        val quiet = object : Journal { override fun note(topic: String, text: String, error: Throwable?) = Unit }
        val muxer = SegmentMuxer(File("."), 2_000_000, 0, true, quiet) {}
        assertTrue(muxer.cutDue(33_333))
        muxer.finish()
        assertFalse(muxer.cutDue(66_666))
    }
}
