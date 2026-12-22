package org.temoin.desktop

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * Portier : seule porte visible depuis le réseau. Il passe chaque connexion au serveur HTTPS, qui n'écoute que sur cet ordinateur,
 * en limitant leur nombre PAR APPAREIL. Sans lui, un seul appareil hostile sur le Wi-Fi occupait toutes les places et empêchait le
 * téléphone de se connecter (défaut trouvé sur le banc d'essai). Il ne déchiffre rien : le secret reste entre le téléphone et le serveur.
 */
class Gate(port: Int, private val target: Int, private val strangers: Int = OTHERS, private val log: (String) -> Unit) : Closeable {
    private val front = ServerSocket().apply { bind(InetSocketAddress(port), 512) }
    private val here = InetAddress.getLoopbackAddress()
    private val origins = ConcurrentHashMap<Int, String>()
    private val open = ConcurrentHashMap.newKeySet<Socket>()

    /** Places prises et connexions récentes d'un appareil. */
    private class Device { var open = 0; var credit = BURST.toDouble(); var at = System.nanoTime(); var warned = 0L }
    private val devices = HashMap<String, Device>()
    private var others = 0

    init { Thread({ accept() }, "portier").apply { isDaemon = true; start() } }

    /** Appareils qui ont déjà donné le bon mot de passe : leurs places ne dépendent plus de celles des inconnus. */
    private val trusted = ConcurrentHashMap.newKeySet<String>()
    fun trust(ip: String) { if (trusted.size < 1000) trusted += ip }

    /** Adresse réelle de l'appareil derrière une connexion vue par le serveur (qui, lui, ne voit que le portier). */
    fun origin(localPort: Int): String? = origins[localPort]

    private fun accept() {
        while (!front.isClosed) {
            val s = try { front.accept() } catch (e: Throwable) { if (front.isClosed) return; Thread.sleep(50); continue }
            var entered: Pair<String, Boolean>? = null
            // Mémoire saturée : cette connexion est perdue, jamais le portier lui-même.
            try {
                val ip = s.inetAddress.hostAddress.substringBefore('%')
                val known = Receiver.isTailscale(s.inetAddress) || s.inetAddress.isLoopbackAddress || ip in trusted
                if (!enter(ip, known)) { runCatching { s.setSoLinger(true, 0); s.close() }; continue }
                entered = ip to known
                Thread.ofVirtual().name("portier").start { try { serve(s, ip) } finally { leave(ip, known) } }
            } catch (e: Throwable) { runCatching { s.close() }; entered?.let { leave(it.first, it.second) } }
        }
    }

    /** Un appareil a droit à [PER_DEVICE] connexions, et les inconnus à [OTHERS] en tout : il reste toujours de la place pour les vôtres (Tailscale, ou déjà reconnus). */
    private fun enter(ip: String, known: Boolean): Boolean = synchronized(devices) {
        val now = System.nanoTime()
        if (devices.size > 2000) devices.values.removeIf { it.open == 0 }
        val d = devices.getOrPut(ip) { Device() }
        d.credit = (d.credit + (now - d.at) / 1e9 * PER_SECOND).coerceAtMost(BURST.toDouble()); d.at = now
        if (d.open < PER_DEVICE && d.credit >= 1 && (known || others < strangers)) { d.open++; d.credit--; if (!known) others++; return true }
        if (now - d.warned > 60_000_000_000L || d.warned == 0L) { d.warned = now; log("Attention : l'appareil $ip ouvre beaucoup trop de connexions, il est limité. Les autres ne sont pas gênés.") }
        false
    }
    private fun leave(ip: String, known: Boolean) = synchronized(devices) { devices[ip]?.let { it.open-- }; if (!known) others-- }

    private fun serve(s: Socket, ip: String) {
        val b = Socket(); var port = 0
        try {
            open += s; open += b
            b.bind(InetSocketAddress(here, 0)); port = b.localPort; origins[port] = ip
            b.connect(InetSocketAddress(here, target), 5_000)
            s.tcpNoDelay = true; b.tcpNoDelay = true
            s.soTimeout = FIRST_BYTE_MS // une connexion qui ne dit rien ne garde pas sa place
            Thread.ofVirtual().name("portier").start { if (copy(s, b)) runCatching { b.shutdownOutput() } else runCatching { b.close() } }
            copy(b, s)
            // Le serveur a fini. Laisser le téléphone lire la réponse, même s'il était encore en train d'envoyer.
            runCatching { s.shutdownOutput(); val end = System.nanoTime() + 2_000_000_000L; while (System.nanoTime() < end && s.isConnected && !s.isClosed && !s.isInputShutdown && b.isConnected && !b.isOutputShutdown) Thread.sleep(20) }
        } catch (e: IOException) { /* connexion perdue : le téléphone recommencera */ } finally {
            runCatching { s.close() }; runCatching { b.close() }; open -= s; open -= b; origins.remove(port)
        }
    }

    /** Recopie tout ce qui arrive. Vrai si l'autre côté a terminé proprement. */
    private fun copy(from: Socket, to: Socket): Boolean = try {
        val buf = ByteArray(1 shl 16); val i = from.getInputStream(); val o = to.getOutputStream(); var first = true
        while (true) { val n = i.read(buf); if (n < 0) break; if (first) { first = false; from.soTimeout = 0 }; o.write(buf, 0, n) } // ensuite, c'est le serveur qui surveille les silences
        true
    } catch (e: IOException) { false }

    override fun close() { front.close(); open.forEach { runCatching { it.close() } } }

    companion object {
        const val PER_DEVICE = 40
        const val OTHERS = 300
        private const val PER_SECOND = 20
        private const val BURST = 60
        private const val FIRST_BYTE_MS = 10_000
    }
}
