package org.temoin.envoi

import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.temoin.PairingCode
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.envoi.Bench.Companion.until

/** Ce qu'un réseau peut faire de pire : silence, faux ordinateur, page web à la place, adresse qui change. */
class BadNetworkTest {
    private val held = HeldCertificate.Builder().commonName("localhost").build()
    private val open = ArrayList<AutoCloseable>()
    @get:Rule val tmp = TemporaryFolder()
    private val notes = ArrayList<String>()
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) { notes += text }
    }

    /** [slow] : débit imposé à l'envoi, en octets par dixième de seconde ; 0, aucun. Relu à chaque demande. */
    private fun server(
        certificate: HeldCertificate = held, slow: () -> Long = { 0 }, answer: (RecordedRequest) -> MockResponse,
    ) =
        MockWebServer().apply {
            val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
            useHttps(tls.sslSocketFactory(), false)
            protocols = listOf(Protocol.HTTP_1_1) // comme le vrai logiciel d'ordinateur
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = answer(request)
                override fun peek() = MockResponse().also {
                    slow().let { rate -> if (rate > 0) it.throttleBody(rate, 100, TimeUnit.MILLISECONDS) }
                }
            }
            start()
            open += AutoCloseable { shutdown() }
        }

    /** Accepte la connexion, puis ne dit plus rien. */
    private fun mute() = ServerSocket(0).also { open += it }.let { "https://127.0.0.1:${it.localPort}" }
    private val MockWebServer.address get() = "https://127.0.0.1:$port"

    private fun computer(vararg urls: String): Computer {
        val print = MessageDigest.getInstance("SHA-256").digest(held.certificate.encoded)
        return Computer(PairingCode("temoin", "secret", print.joinToString(":") { "%02X".format(it) }, urls.toList()),
            journal) { _, _ -> }
    }

    private fun good(r: RecordedRequest) = MockResponse().setResponseCode(if (r.method == "HEAD") 200 else 201)
    private fun content(size: Int = 1000) = Content.of(ByteArray(size))
    private val path = "Temoin/prise/morceaux/seg_000001.mp4"

    @After fun close() = open.forEach { it.close() }

    /** Rien n'est reçu tant que l'ordinateur ne l'a pas dit clairement : ni page web, ni redirection. */
    @Test fun aWebPageOrARedirectIsNeverAReceivedVideo() = runBlocking {
        for (code in listOf(200, 202, 301, 302, 307)) {
            val s = server {
                if (it.method != "PUT") good(it)
                else MockResponse().setResponseCode(code).setHeader("Location", "/ailleurs")
            }
            assertEquals(Answer.Refused(code), computer(s.address).send(path, content()))
            repeat(s.requestCount) { assertFalse("aucune redirection suivie", s.takeRequest().path == "/ailleurs") }
        }
    }

    /**
     * « Renvoyer » une grosse vidéo : elle avance même avant d'être finie. En quittant la maison, elle s'arrête au lieu
     * de continuer sur le forfait à travers Tailscale ; au retour, elle repart et arrive.
     */
    @Test fun aBigVideoNeverContinuesOnMobileData() = runBlocking {
        val kept = Collections.synchronizedList(ArrayList<String>())
        var rate = 100_000L
        val s = server(slow = { rate }) { r ->
            // Coupé en route, le vrai logiciel ne garde rien.
            val whole = r.bodySize == r.getHeader("Content-Length")?.toLong()
            if (r.method == "PUT" && whole) kept += r.path!!.substringAfterLast('/')
            good(r)
        }
        val take = File(tmp.root, "2026-12-26_10-00-00_abcdefgh").apply { mkdirs() }
        Manifest.close(take, "Témoin", journal) { 0 }
        val video = File(take, "${take.name}.mp4").apply { writeBytes(ByteArray(BIG)) }
        var mobile = false
        val computer = computer(s.address)
        val outbox = Outbox(tmp.root, computer.id, journal, { if (mobile) Allowed.LIGHT_ONLY else Allowed.ALL })
        val sender = Sender(computer, outbox, journal)
        val job = launch(Dispatchers.IO) { sender.run() }
        assertTrue(sender.again(take.name, "Témoin"))
        // Vu du téléphone : l'ordinateur note l'arrivée un instant avant que sa réponse ne soit lue.
        until("la liste") { sender.progress.first == 1L }
        assertEquals(listOf(Manifest.NAME), kept.toList())
        val before = sender.progress
        until("la vidéo avance") { sender.progress.second > before.second + 300_000 }
        assertEquals("sans être finie", before.first, sender.progress.first)
        mobile = true
        sender.networkChanged(Allowed.LIGHT_ONLY)
        delay(500)
        val stopped = sender.progress
        delay(1_000)
        assertEquals("plus rien ne part", stopped, sender.progress)
        val gone = stopped.second - before.second
        assertTrue("$gone octets partis sur $BIG, reçus : $kept", gone < BIG && video.name !in kept)
        mobile = false
        rate = 0
        sender.networkChanged()
        until("la vidéo") { Receipts.whole(take) }
        job.cancelAndJoin()
    }

    /** Un appareil qui prend l'adresse de l'ordinateur ne reçoit pas une seule demande, donc pas le mot de passe. */
    @Test fun anImpostorGetsNotEvenThePassword() = runBlocking {
        val s = server(HeldCertificate.Builder().commonName("localhost").build(), answer = ::good)
        assertEquals(Answer.Stranger, computer(s.address).send(path, content()))
        assertEquals(0, s.requestCount)
    }

    /** Une connexion muette est abandonnée en quelques secondes, et l'autre adresse sert. */
    @Test fun aMuteAddressDoesNotHoldTheOthers() = runBlocking {
        val s = server(answer = ::good)
        val c = computer(mute(), s.address)
        val ms = measureTimeMillis { assertEquals(Answer.Kept, c.send(path, content())) }
        assertTrue("$ms ms", ms < 2_000)
    }

    /** Après un changement de réseau, toutes les adresses sont essayées à nouveau. */
    @Test fun afterANetworkChangeAllAddressesAreTriedAgain() = runBlocking {
        val first = server(answer = ::good)
        val second = server(answer = ::good)
        val c = computer(first.address, second.address)
        assertEquals(Answer.Kept, c.send(path, content()))
        assertEquals("la première suffit", 0, second.requestCount)
        first.shutdown()
        c.networkChanged()
        assertEquals(Answer.Kept, c.send(path, content()))
        assertTrue(second.requestCount > 0)
    }

    /** L'adresse qui marchait disparaît sans que le téléphone ne soit prévenu. */
    @Test fun whenTheAddressDisappearsAnotherTakesOver() = runBlocking {
        val first = server(answer = ::good)
        val second = server(answer = ::good)
        val c = computer(first.address, second.address)
        assertEquals(Answer.Kept, c.send(path, content()))
        first.shutdown()
        assertEquals(Answer.Kept, c.send(path, content()))
    }

    /** Un inconnu a pris l'ancienne adresse : la vraie est cherchée ailleurs. */
    @Test fun aStrangerAtTheOldAddressDoesNotStopSending() = runBlocking {
        val stranger = server(HeldCertificate.Builder().commonName("localhost").build(), answer = ::good)
        val s = server(answer = ::good)
        assertEquals(Answer.Kept, computer(stranger.address, s.address).send(path, content()))
        assertEquals(0, stranger.requestCount)
    }

    /** Disque plein : on redemande avant de renvoyer toute la vidéo. */
    @Test fun aFullDiskIsAskedAboutBeforeSendingAgain() = runBlocking {
        var full = true
        var received = 0
        val s = server {
            if (it.method == "PUT") received++
            when {
                it.method == "PUT" && full -> MockResponse().setResponseCode(507)
                it.method == "HEAD" && full -> good(it).setHeader("X-Temoin-Disque", "plein")
                else -> good(it)
            }
        }
        val c = computer(s.address)
        repeat(4) { assertEquals(Answer.Full, c.send(path, content())) }
        assertEquals("un seul envoi inutile", 1, received)
        full = false
        assertEquals(Answer.Kept, c.send(path, content()))
    }

    /** Un code dont aucune adresse n'est utilisable ne fait pas tomber l'application. */
    @Test fun aCodeWithoutUsableAddressIsOnlySilent() = runBlocking {
        assertTrue(computer("https://pc_salon!:99999").check() is Answer.Silent)
    }

    /** Personne ne répond : c'est dit vite, et sans l'adresse dans le diagnostic. */
    @Test fun silenceIsNamedWithoutTheAddress() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val a = computer("https://127.0.0.1:$port").send(path, content())
        assertTrue("$a", a is Answer.Silent)
        assertFalse("$a $notes", "127" in "$a $notes" || "$port" in "$a $notes")
    }

    /** Trente secondes au débit imposé : même une machine très chargée la coupe avant la fin. */
    private companion object { const val BIG = 30_000_000 }
}
