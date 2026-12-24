package org.temoin.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameCountTest {
    @Test fun regularImagesAreNotLost() {
        val c = FrameCount()
        for (i in 0 until 300) c.add(i * 33_333L + i % 3 * 4_000L) // petit tremblement habituel
        assertEquals("300 images, 0 perdues, plus long trou 0 ms", c.toString())
    }

    @Test fun missingImagesAreCountedAndLongGapsReported() {
        val c = FrameCount()
        c.add(0)
        assertEquals(0L, c.add(100_000)) // deux images manquent
        assertEquals(1_000_000L, c.add(1_100_000)) // vingt-neuf de plus
        assertEquals("3 images, 31 perdues, plus long trou 1000 ms", c.toString())
    }
}
