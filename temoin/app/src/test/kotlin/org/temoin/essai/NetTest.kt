package org.temoin.essai

import android.net.NetworkCapabilities.TRANSPORT_CELLULAR
import android.net.NetworkCapabilities.TRANSPORT_VPN
import android.net.NetworkCapabilities.TRANSPORT_WIFI
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.temoin.essai.send.Net

/** Dehors, la haute qualité ne part jamais sur le forfait ; à la maison, elle part, Tailscale allumé ou non. */
class NetTest {
    private val wifi = Net(setOf(TRANSPORT_WIFI), free = true, works = true)
    private val mobile = Net(setOf(TRANSPORT_CELLULAR), free = false, works = true)

    /** Réseau des appels en 4G : Android le dit gratuit, mais il ne mène pas à Internet. */
    private val calls = Net(setOf(TRANSPORT_CELLULAR), free = true, works = false)
    private fun tailscale(vararg over: Int) = Net(over.toSet() + TRANSPORT_VPN, free = false, works = true)

    @Test fun withoutAVpnTheNetworkSaysIt() {
        assertFalse(Net.counted(wifi, listOf(wifi, calls)))
        assertTrue(Net.counted(mobile, listOf(mobile, calls)))
    }

    @Test fun theCallNetworkDoesNotMakeMobileDataFree() {
        val street = tailscale(TRANSPORT_CELLULAR)
        assertTrue(Net.counted(street, listOf(street, mobile, calls)))
        assertTrue("même s'il se dit relié à Internet", Net.counted(street, listOf(mobile, calls.copy(works = true))))
    }

    @Test fun atHomeTailscaleIsCarriedByTheWifi() {
        val home = tailscale(TRANSPORT_WIFI)
        assertFalse(Net.counted(home, listOf(home, wifi, calls)))
        assertTrue("Wi-Fi partagé par un autre téléphone", Net.counted(home, listOf(home, wifi.copy(free = false))))
    }

    /** Le Wi-Fi s'éloigne : encore là, mais Tailscale est déjà passé sur la 4G. */
    @Test fun aWifiThatNoLongerCarriesTailscaleDoesNotCount() =
        assertTrue(Net.counted(tailscale(TRANSPORT_CELLULAR), listOf(wifi, mobile)))

    @Test fun aVpnThatDoesNotSayWhatCarriesItFollowsTheWifi() {
        assertFalse(Net.counted(tailscale(), listOf(wifi, calls)))
        assertTrue(Net.counted(tailscale(), listOf(mobile, calls)))
    }

    @Test fun tailscaleAloneIsNotANetwork() {
        assertFalse(Net.online(tailscale(), listOf(tailscale(), calls)))
        assertTrue(Net.online(tailscale(TRANSPORT_CELLULAR), listOf(mobile, calls)))
        assertTrue(Net.online(mobile, emptyList()))
    }
}
