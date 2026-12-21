package org.temoin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetTest {
    @Test fun recognisesTailscaleAddresses() {
        assertTrue(Net.isTailscaleHost("100.64.0.1")); assertTrue(Net.isTailscaleHost("100.101.102.103"))
        assertTrue(Net.isTailscaleHost("100.127.255.254")); assertTrue(Net.isTailscaleHost("mon-pc.tail1234.ts.net"))
        assertFalse(Net.isTailscaleHost("100.128.0.1")); assertFalse(Net.isTailscaleHost("100.63.0.1"))
        assertFalse(Net.isTailscaleHost("192.168.1.94")); assertFalse(Net.isTailscaleHost(null))
    }
}
