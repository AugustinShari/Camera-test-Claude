package org.temoin

import org.bouncycastle.tsp.TimeStampRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.security.MessageDigest

class TimeStampTest {
    @Test fun requestEncodesSha256OfManifest() {
        val h = MessageDigest.getInstance("SHA-256").digest("manifeste".toByteArray())
        val parsed = TimeStampRequest(TimeStamp.request(h).encoded)
        assertArrayEquals(h, parsed.messageImprintDigest)
    }
}
