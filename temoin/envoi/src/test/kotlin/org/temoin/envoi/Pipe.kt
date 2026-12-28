package org.temoin.envoi

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Le réseau entre les deux, plus ou moins lent, que l'on peut couper. */
class Pipe(private val target: Int) : AutoCloseable {
    private val front = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val live = Collections.synchronizedList(ArrayList<Socket>())
    val bytesPerSecond = AtomicLong(0)

    /** Retard de chaque paquet, dans chaque sens. */
    val lateMs = AtomicLong(0)
    val passed = AtomicLong(0)
    val port get() = front.localPort

    init {
        thread(isDaemon = true) {
            while (true) {
                val a = try { front.accept() } catch (_: java.io.IOException) { break }
                val b = Socket("127.0.0.1", target)
                live += listOf(a, b)
                copy(a, b, up = true)
                copy(b, a, up = false)
            }
        }
    }

    private fun copy(a: Socket, b: Socket, up: Boolean) = thread(isDaemon = true) {
        val buffer = ByteArray(16_384)
        try {
            while (true) {
                val n = a.getInputStream().read(buffer)
                if (n < 0) break
                lateMs.get().let { if (it > 0) Thread.sleep(it) }
                b.getOutputStream().write(buffer, 0, n)
                if (!up) continue
                passed.addAndGet(n.toLong())
                bytesPerSecond.get().let { if (it > 0) Thread.sleep(n * 1000L / it) }
            }
        } catch (_: java.io.IOException) { // coupé
        }
        a.close()
        b.close()
    }

    fun cut() = synchronized(live) {
        live.forEach(Socket::close)
        live.clear()
    }

    override fun close() {
        front.close()
        cut()
    }
}
