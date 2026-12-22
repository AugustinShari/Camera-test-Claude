package org.temoin

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Aide réseau : reconnaître une adresse Tailscale et savoir si le VPN Tailscale est actif sur le téléphone. */
object Net {
    /** 100.64.0.0/10 (adresses Tailscale) ou nom MagicDNS en .ts.net. */
    fun isTailscaleHost(host: String?): Boolean {
        host ?: return false
        if (host.endsWith(".ts.net")) return true
        val p = host.split('.').mapNotNull { it.toIntOrNull() }
        return p.size == 4 && p[0] == 100 && p[1] in 64..127
    }

    const val TAILSCALE_APP = "com.tailscale.ipn"

    fun tailscaleInstalled(c: Context): Boolean = runCatching { c.packageManager.getPackageInfo(TAILSCALE_APP, 0) }.isSuccess

    /** Tailscale est connecté : un VPN actif qui porte une adresse Tailscale (un autre VPN ne compte pas). */
    fun tailscaleActive(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
                cm.getLinkProperties(n)?.linkAddresses.orEmpty().any { isTailscaleHost(it.address.hostAddress) }
        }
    }.getOrDefault(false)
}
