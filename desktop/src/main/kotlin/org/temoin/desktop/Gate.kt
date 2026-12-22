package org.temoin.desktop

import java.io.Closeable
import java.io.IOException
import java.net.Inet6Address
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

    /** Une place : [known] n'est pas compté parmi les inconnus. */
    private class Seat(val socket: Socket, val ip: String, val known: Boolean) { val since = System.nanoTime() }
    /** Places prises et connexions récentes d'un appareil. */
    private class Device { val seats = LinkedHashSet<Seat>(); var credit = BURST.toDouble(); var at = System.nanoTime(); var warned = 0L }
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
            var entered: Seat? = null
            // Mémoire saturée : cette connexion est perdue, jamais le portier lui-même.
            try {
                if (fromInternet(s.inetAddress)) { cut(s); continue }
                val ip = who(s.inetAddress)
                val known = Receiver.isTailscale(s.inetAddress) || s.inetAddress.isLoopbackAddress || ip in trusted
                val seat = enter(Seat(s, ip, known)) ?: run { cut(s); null } ?: continue
                entered = seat
                Thread.ofVirtual().name("portier").start { try { serve(s, ip) } finally { leave(seat) } }
            } catch (e: Throwable) { runCatching { s.close() }; entered?.let(::leave) }
        }
    }

    private fun cut(s: Socket) = runCatching { s.setSoLinger(true, 0); s.close() }

    /**
     * Un appareil a droit à [PER_DEVICE] connexions, et les inconnus à [OTHERS] en tout : il reste toujours de la place pour les vôtres (Tailscale, ou
     * déjà reconnus). Plus de place pour un inconnu ? Elle est prise à une connexion qui traîne, chez celui qui en occupe le plus, jamais refusée au
     * nouveau venu : c'est peut-être votre téléphone, que cet ordinateur ne reconnaît pas encore (il vient de redémarrer, par exemple).
     */
    private fun enter(seat: Seat): Seat? = synchronized(devices) {
        val ip = seat.ip
        val now = System.nanoTime()
        if (devices.size > 2000) devices.values.removeIf { it.seats.isEmpty() }
        val d = devices.getOrPut(ip) { Device() }
        d.credit = (d.credit + (now - d.at) / 1e9 * PER_SECOND).coerceAtMost(BURST.toDouble()); d.at = now
        if (d.seats.size < PER_DEVICE && d.credit >= 1) {
            if (!seat.known && others >= strangers) devices.values.flatMap { x -> x.seats.map { it to x.seats.size } }.filter { (x, _) -> !x.known && x.ip != ip && x.ip !in trusted }
                .maxWithOrNull(compareBy({ (x, _) -> now - x.since > LINGERS_NS }, { it.second }, { (x, _) -> now - x.since }))?.let { (old, _) -> leave(old); cut(old.socket) }
            if (seat.known || others < strangers) { d.seats += seat; d.credit--; if (!seat.known) others++; return seat }
        }
        if (now - d.warned > 60_000_000_000L || d.warned == 0L) { d.warned = now; 
            log(if (d.seats.size >= PER_DEVICE || d.credit < 1) "Attention : l'appareil $ip ouvre beaucoup trop de connexions, il est limité. Les autres ne sont pas gênés."
                else "Attention : trop d'appareils inconnus se connectent en même temps, $ip doit attendre. Vos téléphones déjà reconnus ne sont pas gênés.") }
        null
    }
    private fun leave(seat: Seat) = synchronized(devices) { if (devices[seat.ip]?.seats?.remove(seat) == true && !seat.known) others-- }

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
        /** Votre téléphone donne son mot de passe bien plus vite que cela, et devient alors intouchable. */
        private const val LINGERS_NS = 3_000_000_000L

        /**
         * Adresse IPv6 publique : jamais votre téléphone, à qui le code ne donne que des adresses IPv4 (Tailscale a aussi une IPv6, mais privée).
         * Sans ce refus, l'ordinateur serait joignable par tout Internet chez ceux dont la box laisse entrer l'IPv6.
         */
        internal fun fromInternet(a: InetAddress) = a is Inet6Address && !a.isLoopbackAddress && !a.isLinkLocalAddress && !a.isSiteLocalAddress && (a.address[0].toInt() and 0xFE) != 0xFC
        /** Un appareil choisit librement la fin de son adresse IPv6 : tout son réseau compte pour un seul, sinon il se ferait passer pour des milliers. */
        internal fun who(a: InetAddress) = if (a is Inet6Address && !a.isLoopbackAddress) a.address.take(8).joinToString("") { "%02x".format(it) } + "::" else a.hostAddress.substringBefore('%')
    }
}
