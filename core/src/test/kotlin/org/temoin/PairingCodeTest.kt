package org.temoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PairingCodeTest {
    private val fp = (0 until 32).joinToString(":") { "%02X".format(it * 7 % 256) }

    @Test fun roundTrip() {
        val c = PairingCode("temoin", "a&b=é 1/2", fp, listOf("https://100.101.1.2:8443", "https://192.168.1.10:8443"))
        assertEquals(c, PairingCode.parse(c.encode()))
    }

    /** Code collé : le numéro est le même des deux côtés, quelles que soient les adresses, et change si une autre app remplace le code. */
    @Test fun controlNumberTellsAReplacedCode() {
        val c = PairingCode("temoin", "secret-1", fp, listOf("https://192.168.1.10:8443")); assertEquals(c.control, PairingCode.parse(c.encode())!!.control)
        assertEquals(c.control, c.copy(urls = listOf("https://100.101.1.2:8443")).control); assertEquals(9, c.control.length)
        val others = listOf(c.copy(password = "secret-2"), c.copy(user = "autre"), c.copy(fingerprint = fp.replaceFirst("00", "01"))); assertEquals(4, (others + c).map { it.control }.toSet().size)
    }

    @Test fun rejectsForeignOrBrokenCodes() {
        assertNull(PairingCode.parse("https://example.org/quelconque"))
        val ok = PairingCode("temoin", "x", fp, listOf("https://192.168.1.10:8443")).encode()
        assertThrows(IllegalArgumentException::class.java) { PairingCode.parse(ok.replace("&f=", "&f=zz")) }
        assertThrows(IllegalArgumentException::class.java) { PairingCode.parse(ok.replace("https", "http")) } // jamais de connexion non chiffrée
        assertThrows(IllegalArgumentException::class.java) { PairingCode.parse(ok.replace("v=1", "v=9")) }
    }
}
