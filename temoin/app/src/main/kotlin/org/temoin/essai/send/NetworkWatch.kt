package org.temoin.essai.send

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.temoin.contrat.Journal

/** Un réseau, réduit à ce qui compte ici. [free] : pas compté sur un forfait. [works] : mène vraiment à Internet. */
data class Net(val kinds: Set<Int>, val free: Boolean, val works: Boolean) {
    val vpn get() = NetworkCapabilities.TRANSPORT_VPN in kinds

    override fun toString() = KINDS.filter { it.key in kinds }.values.joinToString(" + ").ifEmpty { "autre" } +
        (if (free) "" else ", compté") + if (works) "" else ", sans Internet"

    companion object {
        private val KINDS = mapOf(
            NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi", NetworkCapabilities.TRANSPORT_CELLULAR to "données mobiles",
            NetworkCapabilities.TRANSPORT_ETHERNET to "câble", NetworkCapabilities.TRANSPORT_VPN to "VPN",
        )
        private val AT_HOME = setOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET)

        /**
         * Le réseau [now] est-il compté sur un forfait ? Avec Tailscale, Android ne montre que lui : c'est le Wi-Fi qui
         * le porte qui répond, parmi [others]. Jamais un réseau mobile : celui des appels (VoLTE) se dit gratuit, alors
         * que rien n'y passe. Si Android ne dit pas ce qui porte le VPN, un vrai Wi-Fi suffit.
         */
        fun counted(now: Net, others: List<Net>): Boolean = !now.free && !(now.vpn && others.any { o ->
            !o.vpn && o.free && o.works && o.kinds.any { it in AT_HOME && (it in now.kinds || now.kinds.size == 1) }
        })

        /** Un VPN reste « connecté » même quand plus rien ne le porte. */
        fun online(now: Net, others: List<Net>): Boolean = !now.vpn || others.any { !it.vpn && it.works }
    }
}

/**
 * Dit si le téléphone a un réseau, s'il est compté (données mobiles), et prévient quand il en change. Jamais lequel :
 * ni nom, ni adresse. [onChange] : appelé à chaque changement, avec vrai si le réseau est maintenant compté.
 */
class NetworkWatch(
    context: Context, private val journal: Journal, private val onChange: (Boolean) -> Unit,
) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val flow = MutableStateFlow(manager.activeNetwork != null)
    val online: StateFlow<Boolean> = flow.asStateFlow()
    private val meter = MutableStateFlow(
        manager.getNetworkCapabilities(manager.activeNetwork)?.let { Net.counted(net(it), others()) } ?: false,
    )

    /** Vrai : ce qui part est compté sur un forfait. */
    val metered: StateFlow<Boolean> = meter.asStateFlow()
    private var said = ""

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            flow.value = true
            onChange(meter.value)
        }

        override fun onLost(network: Network) {
            flow.value = false
            say("aucun")
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            val now = net(capabilities)
            val others = if (now.vpn) others() else emptyList()
            flow.value = Net.online(now, others)
            val counted = Net.counted(now, others)
            val behind = others.filter { !it.vpn }.joinToString(" ; ")
            val carried = if (now.vpn) " (porté par : $behind)" else ""
            say("$now$carried${if (counted) " : compté sur le forfait" else ""}")
            if (counted == meter.value) return
            meter.value = counted
            onChange(counted) // Tailscale reste le même réseau quand le téléphone passe de la 4G au Wi-Fi
        }
    }

    private fun net(c: NetworkCapabilities) = Net(
        KNOWN.filter(c::hasTransport).toSet(), c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
        c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
    )

    @Suppress("DEPRECATION") // la liste est demandée quand quelque chose change : la suivre en continu n'apporte rien
    private fun others() = manager.allNetworks.mapNotNull(manager::getNetworkCapabilities).map(::net)

    fun start() = manager.registerDefaultNetworkCallback(callback)

    private fun say(now: String) {
        if (now == said) return
        said = now
        journal.note("réseau", now)
    }

    private companion object {
        val KNOWN = listOf(
            NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_CELLULAR,
            NetworkCapabilities.TRANSPORT_ETHERNET, NetworkCapabilities.TRANSPORT_VPN,
        )
    }
}
