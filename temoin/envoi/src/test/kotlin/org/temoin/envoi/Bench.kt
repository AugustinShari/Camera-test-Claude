package org.temoin.envoi

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.temoin.PairingCode
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import org.temoin.desktop.Notices
import org.temoin.desktop.Receiver
import java.io.File
import java.net.ServerSocket
import java.util.Collections

/** Le vrai logiciel d'ordinateur (1.5.0), et de quoi filmer sans caméra. */
class Bench(private val root: File) : AutoCloseable {
    val notes: MutableList<String> = Collections.synchronizedList(ArrayList())
    val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) { notes += "$topic : $text" }
    }
    val port = ServerSocket(0).use { it.localPort }
    val log: MutableList<String> = Collections.synchronizedList(ArrayList())
    val arrived: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val reception = File(root, "ordinateur")
    val receiver = Receiver(File(root, "reglages"), { arrived += it.name }) { log += it }.also {
        it.folder = reception
        it.port = port
    }

    /** Avis partis vers le service de Google, tels que l'ordinateur les a écrits, avant chiffrement. */
    val notices: MutableList<ByteArray> = Collections.synchronizedList(ArrayList())
    val notifier = Notices(File(root, "reglages"), { log += it }, receiver::takesHere) { content, _, _ ->
        notices += content
        201
    }.also { receiver.notices = it }
    val phone = File(root, "telephone").apply { mkdirs() }

    fun code(vararg urls: String = arrayOf("https://127.0.0.1:$port")): PairingCode =
        PairingCode.parse(receiver.pairingCode(urls.map { Receiver.Address(it, false) }))!!

    fun computer(code: PairingCode = code()) = Computer(code, journal) { _, _ -> }
    fun outbox(computer: Computer) = Outbox(phone, computer.id, journal)

    /** Fichier reçu sur l'ordinateur. */
    fun there(take: String, path: String) = File(reception, "Temoin/$take/$path")

    fun take(name: String = "2026-12-25_10-00-00_abcdefgh") = Filming(File(phone, name))

    inner class Filming(val dir: File) {
        val list = Manifest.begin(dir.apply { File(this, Names.PIECES_DIR).mkdirs() }, "Témoin essai", journal)
        private var n = 0

        fun piece(size: Int = 50_000): File {
            val f = File(dir, "${Names.PIECES_DIR}/${Names.piece(++n)}")
            f.writeBytes(ByteArray(size) { (it * 31 + n).toByte() })
            list.add(f, (n - 1) * 2_000_000L, 2_000_000L)
            return f
        }
    }

    /** Rien n'est arrivé en double ni autrement que le téléphone ne l'a envoyé. */
    fun clean(take: String) = there(take, "").walkTopDown().none {
        ".autre-version" in it.name || "reception" == it.extension
    }

    override fun close() {
        receiver.stop()
        notifier.close()
    }

    companion object {
        suspend fun until(what: String, ms: Long = 15_000, done: () -> Boolean) = try {
            withTimeout(ms) { while (!done()) delay(20) }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("jamais arrivé : $what")
        }
    }
}
