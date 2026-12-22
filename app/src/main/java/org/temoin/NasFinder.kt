package org.temoin

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Trouve le NAS sur le Wi-Fi, sans adresse à taper : essaie les ports WebDAV habituels de chaque appareil du
 * réseau local (Synology 5006, TerraMaster 474, QNAP/Nextcloud 443…), puis identifie ceux qui répondent.
 * Aucun identifiant n'est envoyé pendant la recherche.
 */
object NasFinder {
    data class Found(val url: String, val ip: String, val port: Int, val name: String, val fingerprint: String)
    data class Result(val devices: List<Found>, val insecure: List<String>, val computer: Boolean)

    private val HTTPS_PORTS = listOf(5006, 474, 443, 8443)
    private val HTTP_PORTS = listOf(5005, 8800) // WebDAV non chiffré : signalé, jamais utilisé
    private const val PC_REALM = "Temoin"

    /** Adresse IPv4 du téléphone sur le Wi-Fi (ou câble), hors VPN. */
    fun localAddress(c: Context): Pair<String, Int>? {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        for (n in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            val la = cm.getLinkProperties(n)?.linkAddresses?.firstOrNull { it.address is Inet4Address } ?: continue
            return la.address.hostAddress!! to la.prefixLength
        }
        return null
    }

    /** Adresses à essayer autour du téléphone : au plus 254 (le réseau d'une box est presque toujours un /24). */
    fun hosts(ip: String, prefix: Int): List<String> {
        val p = ip.split('.').map { it.toInt() }
        if (p.size != 4) return emptyList()
        val addr = (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3]
        val bits = prefix.coerceIn(24, 30)
        val mask = -1 shl (32 - bits)
        val net = addr and mask
        val size = (1 shl (32 - bits)) - 2
        return (1..size).map { net + it }.filter { it != addr }
            .map { a -> "${a ushr 24 and 255}.${a ushr 16 and 255}.${a ushr 8 and 255}.${a and 255}" }
    }

    /** WebDAV (ou demande d'identifiant), et pas une simple page d'administration. */
    fun looksLikeWebDav(status: Int, dav: Boolean): Boolean = dav || status == 207 || status == 401

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun scan(c: Context, progress: (Int, Int) -> Unit = { _, _ -> }): Result = withContext(Dispatchers.IO) {
        val (ip, prefix) = localAddress(c) ?: return@withContext Result(emptyList(), emptyList(), false)
        val hosts = hosts(ip, prefix)
        val pool = Dispatchers.IO.limitedParallelism(128)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        coroutineScope {
            val open = hosts.map { h ->
                async(pool) {
                    val ports = (HTTPS_PORTS + HTTP_PORTS).filter { portOpen(h, it) }
                    progress(done.incrementAndGet(), hosts.size)
                    h to ports
                }
            }.awaitAll().filter { it.second.isNotEmpty() }
            val identified = open.flatMap { (h, ports) -> ports.filter { it in HTTPS_PORTS }.map { h to it } }
                .map { (h, port) -> async(pool) { identify(h, port) } }
                .awaitAll().filterNotNull()
            val computer = identified.any { it.second }
            val devices = identified.filter { !it.second }.map { it.first }
            val insecure = open.filter { (h, ports) -> ports.any { it in HTTP_PORTS } && devices.none { it.ip == h } }.map { it.first }
            Result(devices.distinctBy { it.ip to it.port }.sortedBy { it.ip }, insecure, computer)
        }
    }

    private fun portOpen(host: String, port: Int): Boolean =
        runCatching { Socket().use { it.connect(InetSocketAddress(host, port), 500); true } }.getOrDefault(false)

    /** Renvoie l'appareil et true si c'est le logiciel d'ordinateur Témoin (à relier par QR code, pas ici). */
    private fun identify(host: String, port: Int): Pair<Found, Boolean>? {
        val url = "https://$host:$port"
        val id = Tls.identify("$url/") ?: return null
        if (id.realm == PC_REALM) return Found(url, host, port, "Ordinateur", id.fingerprint) to true
        if (!looksLikeWebDav(id.status, id.dav)) return null
        val dns = runCatching { InetAddress.getByName(host).canonicalHostName }.getOrNull()?.takeIf { it != host }
        val cn = Regex("CN=([^,]+)").find(id.subject)?.groupValues?.get(1)?.trim()
        val brand = when {
            port == 474 -> "TerraMaster"
            port == 5006 -> "Synology"
            else -> null
        }
        val name = listOfNotNull(brand, dns ?: cn).distinct().joinToString(" · ").ifEmpty { "NAS" }
        return Found(url, host, port, name, id.fingerprint) to false
    }
}
