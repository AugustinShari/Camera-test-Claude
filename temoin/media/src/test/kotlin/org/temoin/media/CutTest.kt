package org.temoin.media

import org.junit.Assert.assertEquals
import org.junit.Test

class CutTest {
    private val two = 2_000_000L

    @Test fun cutsFallOnRoundTimesWithoutDrift() {
        assertEquals(1_900_000L, SegmentMuxer.cutAfter(0, two))
        assertEquals(3_900_000L, SegmentMuxer.cutAfter(2_033_000, two)) // image clé en retard : pas de dérive
        assertEquals(3_900_000L, SegmentMuxer.cutAfter(1_967_000, two)) // en avance
        assertEquals(601_900_000L, SegmentMuxer.cutAfter(600_010_000, two))
    }
}
