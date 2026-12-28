package org.temoin.envoi

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.temoin.contrat.Names
import org.temoin.envoi.Bench.Companion.until
import java.io.File

/** Deuxième relecture de sécurité : ce qui empêchait encore d'arriver, ou de le dire. Contre le vrai logiciel. */
class MovedOrSlowTest {
    @get:Rule val tmp = TemporaryFolder()
    private val bench by lazy { Bench(tmp.root).also { it.receiver.start() } }
    private val pipe by lazy { Pipe(bench.port) }
    private var job: Job? = null

    @After fun close() = runBlocking {
        job?.cancelAndJoin()
        pipe.close()
        bench.close()
    }

    private fun start(): Sender {
        val c = bench.computer(bench.code("https://127.0.0.1:${pipe.port}"))
        return Sender(c, Outbox(bench.phone, c.id, bench.journal), bench.journal)
            .also { s -> job = CoroutineScope(Dispatchers.IO).launch { s.run() } }
    }

    /** Autre dossier de réception choisi là-bas, Témoin resté en mémoire ici : plus rien n'arrivait. */
    @Test fun anotherFolderChosenThereStillReceives() = runBlocking {
        val sender = start()
        assertEquals(Answer.Kept, sender.check())
        val other = File(tmp.root, "grand-disque").apply { mkdirs() }
        bench.receiver.folder = other
        val t = bench.take()
        repeat(3) { t.piece() }
        sender.follow(t.dir, t.list)
        t.list.finish()
        sender.poke()
        until("tout est arrivé") { Receipts.whole(t.dir) }
        assertEquals(3, File(other, "Temoin/${t.dir.name}/${Names.PIECES_DIR}").list()!!.size)
    }

    /** Réseau saturé : trois secondes et demie par aller-retour. Lentement, mais la prise part. */
    @Test fun aVerySlowNetworkStillSends() = runBlocking {
        pipe.lateMs.set(1_750)
        val t = bench.take()
        t.piece(2_000)
        t.list.finish()
        start()
        until("premier morceau", 60_000) { bench.there(t.dir.name, "morceaux/" + Names.piece(1)).exists() }
    }

    /** Supprimées là-bas, et la question « toujours là ? » interrompue : chacune est dite, une fois. */
    @Test fun whatIsMissingIsSaidEvenIfInterrupted() = runBlocking {
        val takes = (1..4).map { bench.take("2026-12-25_10-00-0${it}_abcdefgh") }
        takes.forEach {
            it.piece()
            it.list.finish()
        }
        val sender = start()
        until("tout est arrivé") { takes.all { Receipts.whole(it.dir) } }
        takes.forEach { bench.there(it.dir.name, "").deleteRecursively() }
        job!!.cancelAndJoin()
        pipe.lateMs.set(100)
        val said = ArrayList<Int>()
        val asking = launch(Dispatchers.IO) { sender.missing { said += it } }
        until("la première est trouvée") { takes.count { !Receipts.whole(it.dir) } > 0 }
        asking.cancelAndJoin()
        assertTrue("interrompue : $said", said.single() in 1..3)
        sender.missing { said += it }
        assertEquals(said.toString(), 4, said.sum())
    }

    /** « Renvoyer » plus gros que la place libre : il attend son tour au lieu de repartir toutes les cinq secondes. */
    @Test fun aVideoTooBigForTheComputerDoesNotLeaveAgainAndAgain() {
        var clock = 1_000_000L
        val outbox = Outbox(bench.phone, "pc", bench.journal) { clock }
        val t = bench.take()
        t.piece()
        t.list.finish()
        File(t.dir, Names.PIECES_DIR).deleteRecursively()
        File(t.dir, Names.video(t.dir.name)).writeBytes(ByteArray(100))
        assertTrue(outbox.again(t.dir.name, "Témoin"))
        outbox.answered(outbox.next()!!, Answer.Kept) // la liste
        val video = outbox.next()!!
        assertTrue(video.whole)
        outbox.answered(video, Answer.Full)
        clock += 50_000
        assertEquals(null, outbox.next())
        assertTrue("pas oubliée", outbox.later())
        clock += 20_000
        assertEquals(video.name, outbox.next()?.name)
    }

    /** L'annonce d'une prise supprimée ici ne se perd pas si son disque est débranché là-bas. */
    @Test fun aFarewellWaitsForTheDisk() = runBlocking {
        val sender = start()
        val t = bench.take()
        t.piece()
        t.list.finish()
        sender.poke()
        until("tout est arrivé") { Receipts.whole(t.dir) }
        val folder = File(tmp.root, "ordinateur")
        val away = File(tmp.root, "debranche")
        assertTrue(folder.renameTo(away))
        assertFalse(sender.tellGone(t.dir.name))
        assertTrue(away.renameTo(folder))
        assertTrue(sender.tellGone(t.dir.name))
        assertTrue(bench.there(t.dir.name, "retiree-du-telephone.txt").exists())
    }
}
