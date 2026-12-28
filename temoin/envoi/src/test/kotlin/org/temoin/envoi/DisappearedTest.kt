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

    /** Autre dossier choisi là-bas en plein envoi, puis Témoin tué : vidéo coupée en deux, et dite à l'abri. */
    @Test fun anotherFolderChosenThenKilled() = runBlocking {
        val t = bench.take()
        repeat(2) { t.piece() }
        t.piece(5_000_000)
        t.list.finish()
        pipe.bytesPerSecond.set(500_000)
        start()
        until("deux morceaux") { bench.there(t.dir.name, "morceaux/" + Names.piece(2)).exists() }
        val other = File(tmp.root, "grand-disque").apply { mkdirs() }
        bench.receiver.folder = other
        pipe.cut()
        val there = File(other, "Temoin/${t.dir.name}/${Names.PIECES_DIR}")
        until("dossier créé dans le nouveau") { there.isDirectory }
        job!!.cancelAndJoin()
        pipe.bytesPerSecond.set(0)
        val again = start()
        until("tout est arrivé", 40_000) { Receipts.whole(t.dir) }
        val arrived = there.list()!!.filter { it[0] != '.' }.sorted()
        assertEquals("depuis le début", (1..3).map(Names::piece), arrived)
        bench.receiver.folder = File(tmp.root, "troisieme").apply { mkdirs() }
        assertEquals("toujours sur cet ordinateur", true, bench.computer().holds(t.dir.name))
        assertTrue("rien à dire au nouveau dossier", again.tellGone(t.dir.name))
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
        assertEquals(Answer.Busy(503), sender.check())
        assertEquals(Link.SILENT, sender.state.value.link)
        val t = bench.take()
        t.piece()
        sender.follow(t.dir, t.list)
        sender.poke()
        delay(1_000)
        assertEquals("rien n'est à l'abri, et c'est dit", Link.SILENT, sender.state.value.link)
        assertFalse("à redire plus tard", sender.tellGone(t.dir.name))
        assertTrue(away.renameTo(folder))
        until("rebranché : tout repart vite", 20_000) { pieces(t.dir.name).size == 1 }
    }
}
