package org.temoin.essai.send

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.temoin.contrat.Journal

/** Dit si le téléphone a un réseau, et prévient quand il en change. Jamais lequel : ni nom, ni adresse. */
class NetworkWatch(context: Context, private val journal: Journal, private val onChange: () -> Unit) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val flow = MutableStateFlow(manager.activeNetwork != null)
    val online: StateFlow<Boolean> = flow.asStateFlow()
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

        override fun onCapabilitiesChanged(network: Network, now: NetworkCapabilities) = say(
            KINDS.filter { now.hasTransport(it.key) }.values.joinToString(" + ").ifEmpty { "autre" },
        )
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
