package org.temoin.essai.send

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.temoin.contrat.Journal

/**
 * Dit si le téléphone a un réseau, s'il est compté (données mobiles), et prévient quand il en change. Jamais lequel :
 * ni nom, ni adresse. Avec Tailscale, Android ne montre que lui : le réseau qui le porte est donc regardé aussi.
 */
class NetworkWatch(context: Context, private val journal: Journal, private val onChange: () -> Unit) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val flow = MutableStateFlow(manager.activeNetwork != null)
    val online: StateFlow<Boolean> = flow.asStateFlow()
    private val meter = MutableStateFlow(
        manager.getNetworkCapabilities(manager.activeNetwork)?.let(::counted) ?: false,
    )

    /** Vrai : la haute qualité attendra un Wi-Fi. */
    val metered: StateFlow<Boolean> = meter.asStateFlow()
    private var kind = ""

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            flow.value = true
            onChange()
        }

        override fun onLost(network: Network) {
            flow.value = false
            say("aucun")
        }

        override fun onCapabilitiesChanged(network: Network, now: NetworkCapabilities) {
            val kinds = KINDS.filter { now.hasTransport(it.key) }.values.joinToString(" + ").ifEmpty { "autre" }
            flow.value = !vpn(now) || carriers().isNotEmpty()
            val counted = counted(now)
            say(if (counted) "$kinds, compté" else kinds)
            if (counted == meter.value) return
            meter.value = counted
            onChange() // Tailscale reste le même réseau quand le téléphone passe de la 4G au Wi-Fi
        }
    }

    private fun vpn(c: NetworkCapabilities) = c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)

    private fun counted(c: NetworkCapabilities) = !free(c) && !(vpn(c) && carriers().any(::free))

    private fun free(c: NetworkCapabilities) = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

    /** Réseaux véritables, ceux qui peuvent porter un VPN. */
    @Suppress("DEPRECATION") // la liste est demandée quand quelque chose change : la suivre en continu n'apporte rien
    private fun carriers() = manager.allNetworks.mapNotNull(manager::getNetworkCapabilities).filter {
        !vpn(it) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun start() = manager.registerDefaultNetworkCallback(callback)

    private fun say(now: String) {
        if (now == kind) return
        kind = now
        journal.note("réseau", now)
    }

    private companion object {
        val KINDS = mapOf(
            NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi", NetworkCapabilities.TRANSPORT_CELLULAR to "données mobiles",
            NetworkCapabilities.TRANSPORT_ETHERNET to "câble", NetworkCapabilities.TRANSPORT_VPN to "VPN",
        )
    }
}
