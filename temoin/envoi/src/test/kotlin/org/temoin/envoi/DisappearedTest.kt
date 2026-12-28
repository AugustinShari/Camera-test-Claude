package org.temoin.envoi

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.temoin.contrat.Names
import org.temoin.envoi.Bench.Companion.until
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Relecture de sécurité du 28/12/2026 : tout ce qui faisait dire « à l'abri » au téléphone alors que l'ordinateur
 * n'avait plus, ou n'avait jamais eu, la vidéo. Contre le vrai logiciel d'ordinateur.
 */
class DisappearedTest {
    @get:Rule val tmp = TemporaryFolder()
    private val bench by lazy { Bench(tmp.root).also { it.receiver.start() } }
    private val pipe by lazy { Pipe(bench.port) }
    private var job: Job? = null
    private var mobile = false

    @After fun close() = runBlocking {
        job?.cancelAndJoin()
        pipe.close()
        bench.close()
    }

    /** Le réseau entre les deux, plus ou moins lent, que l'on peut couper. */
    private class Pipe(private val target: Int) : AutoCloseable {
        private val front = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val live = Collections.synchronizedList(ArrayList<Socket>())
        val bytesPerSecond = AtomicLong(0)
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

    private fun start(): Sender {
        val c = bench.computer(bench.code("https://127.0.0.1:${pipe.port}"))
        val allowed = { if (mobile) Allowed.LIGHT_ONLY else Allowed.ALL }
        return Sender(c, Outbox(bench.phone, c.id, bench.journal, allowed), bench.journal)
            .also { s -> job = CoroutineScope(Dispatchers.IO).launch { s.run() } }
    }

    private fun pieces(take: String) =
        bench.there(take, Names.PIECES_DIR).list().orEmpty().filter { it[0] != '.' }.sorted()

    /** Trois morceaux, dont un gros ; deux sont arrivés quand la personne supprime la prise sur l'ordinateur. */
    private fun halfGone(then: suspend (take: String, again: Sender) -> Unit) = runBlocking {
        val t = bench.take()
        val name = t.dir.name
        repeat(2) { t.piece() }
        t.piece(5_000_000)
        t.list.finish()
        pipe.bytesPerSecond.set(500_000)
        start()
        until("deux morceaux") { bench.there(name, "morceaux/" + Names.piece(2)).exists() }
        job!!.cancelAndJoin()
        pipe.cut()
        delay(300)
        bench.there(name, "").deleteRecursively()
        then(name, start())
        pipe.bytesPerSecond.set(0)
        until("tout est arrivé", 40_000) { Receipts.whole(t.dir) }
        assertEquals("depuis le début", (1..3).map(Names::piece), pieces(name))
        assertTrue("et sa liste", bench.there(name, "manifest.json").exists())
    }

    private suspend fun recreated(take: String) {
        val before = pipe.passed.get()
        until("dossier recréé, morceau en route") {
            bench.there(take, Names.PIECES_DIR).isDirectory && pipe.passed.get() > before + 300_000
        }
    }

    @Test fun recreatedThenOnMobileData() = halfGone { take, sender ->
        recreated(take)
        mobile = true
        sender.networkChanged(Allowed.LIGHT_ONLY)
        delay(500)
        mobile = false
        sender.networkChanged(Allowed.ALL)
    }

    @Test fun recreatedThenKilled() = halfGone { take, _ ->
        recreated(take)
        job!!.cancelAndJoin()
        start()
    }

    /** Réseau coupé à l'instant où le dossier vient d'être recréé : la réponse ne revient jamais. */
    @Test fun recreatedAndTheAnswerIsLost() = halfGone { take, _ ->
        while (!bench.there(take, "").isDirectory) delay(1)
        pipe.cut()
    }

    @Test fun aNewComputerDoesNotInheritTheWholeTake() = runBlocking {
        val old = bench.computer()
        val t = bench.take()
        t.piece()
        t.list.finish()
        val outbox = bench.outbox(old)
        while (true) outbox.next()?.let { outbox.answered(it, old.send(it.path, it.content)) } ?: break
        assertTrue(Receipts.whole(t.dir, old.id))
        assertFalse(Receipts.whole(t.dir, "un-autre"))
        assertTrue("ses morceaux ne servent plus", Receipts.whole(t.dir))
    }

    /** « Haute qualité seulement », tout est arrivé sauf la liste finie, puis la personne change d'avis en 4G. */
    @Test fun aMissingLastListIsNotForgotten() = runBlocking {
        val c = bench.computer()
        val outbox = Outbox(bench.phone, c.id, bench.journal, { if (mobile) Allowed.LIGHT_ONLY else Allowed.ALL })
        val t = bench.take()
        t.piece()
        outbox.follow(t.dir, t.list)
        while (true) outbox.next()?.let { outbox.answered(it, c.send(it.path, it.content)) } ?: break
        t.list.finish()
        mobile = true
        assertNull("rien ne part en 4G", outbox.next())
        mobile = false
        assertEquals("manifest.json", outbox.next()?.name)
    }

    /** Disque débranché là-bas : « Vérifier » ne doit pas répondre que tout va bien. */
    @Test fun aMissingFolderIsNotAGoodComputer() = runBlocking {
        val folder = File(tmp.root, "ordinateur")
        val sender = start()
        assertEquals(Answer.Kept, sender.check())
        val away = File(tmp.root, "debranche")
        assertTrue(folder.renameTo(away))
        assertEquals(Answer.Busy(409), sender.check())
        assertEquals(Link.SILENT, sender.state.value.link)
        val t = bench.take()
        t.piece()
        sender.follow(t.dir, t.list)
        sender.poke()
        delay(1_000)
        assertEquals("rien n'est à l'abri, et c'est dit", Link.SILENT, sender.state.value.link)
        assertTrue(away.renameTo(folder))
        until("rebranché : tout repart vite", 20_000) { pieces(t.dir.name).size == 1 }
    }
}
