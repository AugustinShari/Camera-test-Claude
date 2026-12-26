package org.temoin.essai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.temoin.essai.send.Tailscale.Companion.isTailscale

/** Reconnaître une adresse de Tailscale, sans la confondre avec celle de la maison. */
class TailscaleTest {
    @Test fun onlyTailscaleAddressesAreRecognised() {
        for (yes in listOf("100.64.0.1", "100.127.255.254", "mon-pc.tail1.ts.net")) assertTrue(yes, isTailscale(yes))
        for (no in listOf(null, "", "192.168.1.10", "100.63.0.1", "100.128.0.1", "10.0.2.2", "fd7a::1", "ts.net.fr"))
            assertFalse("$no", isTailscale(no))
    }
}
