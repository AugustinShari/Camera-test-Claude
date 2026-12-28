package org.temoin.envoi

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.temoin.Notice
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import org.temoin.envoi.Bench.Companion.until

/** L'envoi contre le vrai logiciel d'ordinateur, sans téléphone : ce que docs/ECHANGE.md promet est tenu. */
class RealComputerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var bench: Bench
    private lateinit var sender: Sender
    private lateinit var job: Job
    private val scope = CoroutineScope(Dispatchers.IO)

    @Before fun open() {
        bench = Bench(tmp.root)
        bench.receiver.start()
        start()
    }

    private fun start(computer: Computer = bench.computer()) {
        sender = Sender(computer, bench.outbox(computer), bench.journal)
        job = scope.launch { sender.run() }
    }

    @After fun close() {
        runBlocking { job.cancelAndJoin() }
        bench.close()
    }

    /** Chaque morceau arrive pendant la prise, puis la prise entière. */
    @Test fun piecesArriveWhileFilmingThenTheWholeTake() = runBlocking {
        val t = bench.take()
        val name = t.dir.name
        sender.expect(t.dir.name)
        sender.follow(t.dir, t.list)
        repeat(3) { i ->
            t.piece()
            sender.poke()
            until("morceau ${i + 1}") { sender.state.value.safeUntilMs == (i + 1) * 2_000L }
        }
        assertEquals(Link.GOOD, sender.state.value.link)
        assertFalse("pas encore à l'abri en entier", name in sender.state.value.arrived)
        t.piece()
        t.list.finish()
        sender.poke()
        until("prise entière") { name in sender.state.value.arrived }
        assertTrue(Receipts.whole(t.dir))
        for (n in 1..4) {
            val path = "${Names.PIECES_DIR}/${Names.piece(n)}"
            assertArrayEquals(t.dir.resolve(path).readBytes(), bench.there(name, path).readBytes())
        }
        assertArrayEquals(t.list.bytes(), bench.there(name, Manifest.NAME).readBytes())
        assertTrue(bench.there(name, "journal-reception.txt").readText().contains("4 morceaux inscrits, fin de prise"))
        assertTrue("rien mis à part par l'ordinateur : ${bench.log}", bench.clean(name))
    }

    /** Ordinateur éteint puis rallumé, tout repart tout seul. */
    @Test fun everythingResumesWhenTheComputerComesBack() = runBlocking {
        val t = bench.take()
        sender.expect(t.dir.name)
        sender.follow(t.dir, t.list)
        t.piece()
        sender.poke()
        until("premier morceau") { sender.state.value.safeUntilMs == 2_000L }
        bench.receiver.stop()
        repeat(3) { t.piece() }
        sender.poke()
        until("ordinateur muet") { sender.state.value.link == Link.SILENT }
        assertEquals("rien n'est dit à l'abri sans confirmation", 2_000L, sender.state.value.safeUntilMs)
        bench.receiver.start()
        until("la suite") { sender.state.value.safeUntilMs == 8_000L }
        t.list.finish()
        sender.poke()
        until("prise entière") { t.dir.name in sender.state.value.arrived }
        assertTrue(bench.clean(t.dir.name))
    }

    /** Application tuée, l'envoi reprend sans rien renvoyer. */
    @Test fun aKilledAppResumesWithoutSendingTwice() = runBlocking {
        val t = bench.take()
        sender.expect(t.dir.name)
        sender.follow(t.dir, t.list)
        repeat(2) { t.piece() }
        sender.poke()
        until("deux morceaux") { sender.state.value.safeUntilMs == 4_000L }
        job.cancelAndJoin()
        t.piece() // terminé juste avant la coupure, jamais envoyé
        Manifest.close(t.dir, "Témoin essai", bench.journal) { 2_000_000 }
        bench.arrived.clear()
        start()
        until("prise entière") { t.dir.name in sender.state.value.arrived }
        assertEquals(listOf(Manifest.NAME, Names.piece(3)), bench.arrived.toList())
        assertTrue("la liste prolonge la précédente : ${bench.log}", bench.clean(t.dir.name))
    }

    /** La prise en cours passe avant les anciennes. */
    @Test fun theLiveTakeGoesFirst() = runBlocking {
        job.cancelAndJoin()
        val old = bench.take("2026-12-24_09-00-00_abcdefgh")
        repeat(3) { old.piece() }
        old.list.finish()
        val computer = bench.computer()
        val outbox = bench.outbox(computer)
        val live = bench.take()
        outbox.follow(live.dir, live.list)
        live.piece()
        assertEquals(live.dir.name, outbox.next()!!.take)
        sender = Sender(computer, outbox, bench.journal)
        job = scope.launch { sender.run() }
        until("morceau de la prise en cours") { bench.there(live.dir.name, "morceaux/${Names.piece(1)}").exists() }
        assertFalse("l'ancienne attend", bench.there(old.dir.name, "").exists())
        live.list.finish()
        sender.poke()
        until("les deux") { sender.state.value.arrived.size == 2 }
    }

    /** Mauvais mot de passe, disque plein et dossier disparu sont reconnus. */
    @Test fun refusalsAreRecognised() = runBlocking {
        assertEquals(Answer.Kept, bench.computer().check())
        val code = bench.code()
        assertEquals(Answer.WrongPassword, bench.computer(code.copy(password = "autre")).check())
        val computer = bench.computer()
        val t = bench.take()
        val path = "Temoin/${t.dir.name}/morceaux/"
        assertEquals(Answer.Kept, computer.send(path + Names.piece(1), Content.of(t.piece())))
        bench.there(t.dir.name, "").deleteRecursively()
        assertEquals("dossier recréé", Answer.Kept, computer.send(path + Names.piece(2), Content.of(t.piece())))
        val refused = computer.send(path + "seg_1.mp4", Content.of(t.piece()))
        assertEquals("nom que l'ordinateur refuse", Answer.Refused(403), refused)
    }

    /** Une erreur imprévue dans l'envoi ne ferme pas l'application : elle est racontée, et l'envoi reste en vie. */
    @Test fun anUnexpectedErrorNeverStopsTheApp() = runBlocking {
        job.cancelAndJoin()
        val told = ArrayList<String>()
        val clumsy = object : Journal {
            override fun note(topic: String, text: String, error: Throwable?) {
                told += text
                check("liaison" !in text) { "panne provoquée" }
            }
        }
        val computer = bench.computer()
        val t = bench.take().apply { piece() }
        sender = Sender(computer, bench.outbox(computer).apply { follow(t.dir, t.list) }, clumsy)
        job = scope.launch { sender.run() }
        until("erreur racontée") { told.any { "erreur imprévue" in it } }
        assertTrue(job.isActive)
    }

    /** Application fermée et rien à envoyer : l'ordinateur n'est jamais contacté, même si le réseau change. */
    @Test fun nothingToSendMeansNoCommunication() = runBlocking {
        repeat(3) {
            sender.networkChanged()
            delay(300)
        }
        assertEquals(Link.UNKNOWN, sender.state.value.link)
        assertTrue("${bench.notes}", bench.notes.isEmpty())
    }

    private suspend fun whole(): Bench.Filming {
        val t = bench.take()
        repeat(2) { t.piece() }
        t.list.finish()
        sender.poke()
        until("prise entière") { t.dir.name in sender.state.value.arrived }
        return t
    }

    /** Supprimée sur l'ordinateur : le téléphone l'apprend une fois, puis « Renvoyer » la fait repartir en entier. */
    @Test fun aVideoDeletedThereCanBeSentAgain() = runBlocking {
        val t = whole()
        val name = t.dir.name
        assertEquals("toujours là", 0, sender.missed())
        t.dir.resolve(Names.PIECES_DIR).deleteRecursively()
        t.dir.resolve(Names.video(name)).writeBytes(ByteArray(300_000) { it.toByte() })
        bench.there(name, "").deleteRecursively()
        assertEquals(1, sender.missed())
        assertEquals("dit une seule fois", 0, sender.missed())
        assertFalse(Receipts.whole(t.dir))
        assertTrue(sender.again(name, "Témoin essai"))
        until("renvoyée") { Receipts.whole(t.dir) }
        assertFalse(Receipts.again(t.dir))
        assertEquals(300_000L, bench.there(name, "$name.mp4").length())
        assertTrue("rien mis à part : ${bench.log}", bench.clean(name))
    }

    /** Avis : le téléphone donne son adresse, l'ordinateur prévient, et seule la vidéo d'ici compte, une seule fois. */
    @Test fun theComputerTellsWhenAVideoIsGone() = runBlocking {
        val t = whole()
        val name = t.dir.name
        assertEquals(bench.notifier.key, sender.noticeKey())
        val elsewhere = address("https://exemple.invalid/")
        assertEquals("autre service refusé", Answer.Refused(400), sender.tellAddress(elsewhere))
        assertEquals(Answer.Kept, sender.tellAddress(address("https://fcm.googleapis.com/fcm/send/")))
        assertFalse("jamais avec les vidéos", bench.there("avis-telephone.json", "").exists())
        bench.there(name, "").deleteRecursively()
        bench.notifier.gone(listOf(name, "2026-01-01_00-00-00_filmeeailleurs"), 0)
        until("avis parti") { bench.notices.isNotEmpty() }
        val marks = Notice.parse(bench.notices.single())
        assertEquals(2, marks.size)
        assertEquals(1, sender.noticed(marks))
        assertFalse(name in sender.state.value.arrived)
        assertEquals("déjà dit", 0, sender.noticed(marks) + sender.missed())
    }

    /** Vidéo renvoyée avant que l'avis ait pu partir : il ne part plus, il dirait faux. */
    @Test fun aVideoSentAgainIsNoLongerAnnounced() = runBlocking {
        val name = whole().dir.name
        sender.tellAddress(address("https://fcm.googleapis.com/fcm/send/"))
        bench.notifier.gone(listOf(name), 300)
        delay(1_000)
        assertEquals(0, bench.notices.size)
    }

    /** Avis retardé, arrivé juste après « Renvoyer » : application ouverte, l'ordinateur a le dernier mot. */
    @Test fun aLateNoticeDoesNotHideAVideoThatCameBack() = runBlocking {
        val name = whole().dir.name
        val late = setOf(Notice.mark(name))
        assertEquals("elle y est encore", 0, sender.missed(late))
        assertTrue(name in sender.state.value.arrived)
        bench.there(name, "").deleteRecursively()
        assertEquals("un autre téléphone", 0, sender.missed(setOf(Notice.mark("autre"))))
        assertEquals("elle n'y est vraiment plus", 1, sender.missed(late))
    }

    private fun address(service: String): ByteArray {
        val key = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"
        val url = "${service}telephone-de-l-essai-0001"
        return """{"url":"$url","p256dh":"$key","auth":"BTBZMqHH6r4Tts7J_aSIgg"}""".toByteArray()
    }

    /** Dossier vidé pendant la prise : ce qui avait été confirmé avant repart, « à l'abri » ne ment pas. */
    @Test fun aFolderEmptiedMidwayIsFilledAgain() = runBlocking {
        val t = bench.take()
        sender.expect(t.dir.name)
        sender.follow(t.dir, t.list)
        repeat(2) { t.piece() }
        sender.poke()
        until("deux morceaux") { sender.state.value.safeUntilMs == 4_000L }
        bench.there(t.dir.name, "").deleteRecursively()
        t.piece()
        t.list.finish()
        sender.poke()
        until("prise entière") { t.dir.name in sender.state.value.arrived }
        for (n in 1..3) assertTrue("$n", bench.there(t.dir.name, "morceaux/${Names.piece(n)}").exists())
    }

    /** « Je ne l'ai plus » : noté là-bas, sans rien y effacer ni y créer. */
    @Test fun tellingItIsGoneDeletesNothing() = runBlocking {
        val t = whole()
        val before = bench.there(t.dir.name, "morceaux").list()!!.size
        assertTrue(sender.tellGone(t.dir.name))
        assertTrue(bench.there(t.dir.name, "retiree-du-telephone.txt").exists())
        assertEquals(before, bench.there(t.dir.name, "morceaux").list()!!.size)
        assertTrue(sender.tellGone("2026-01-01_00-00-00_abcdefgh"))
        assertFalse(bench.there("2026-01-01_00-00-00_abcdefgh", "").exists())
    }

    /** Un faux ordinateur est refusé et ne reçoit rien. */
    @Test fun anImpostorNeverReceivesAnything() = runBlocking {
        val code = bench.code()
        val other = code.copy(fingerprint = code.fingerprint.reversed())
        assertEquals(Answer.Stranger, bench.computer(other).check())
        assertFalse(bench.there("", "").exists())
        assertTrue("aucune demande n'est arrivée jusqu'à lui : ${bench.log}", bench.log.none { "refusées" in it })
    }

    private suspend fun Sender.missed(marks: Set<String>? = null): Int {
        var n = -1
        missing(marks) { n = it }
        return n
    }
}
