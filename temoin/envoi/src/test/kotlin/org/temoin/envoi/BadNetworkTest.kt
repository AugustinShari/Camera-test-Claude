package org.temoin.envoi

import kotlinx.coroutines.runBlocking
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
import org.junit.Test
import org.temoin.PairingCode
import org.temoin.contrat.Journal
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.system.measureTimeMillis

/** Ce qu'un réseau peut faire de pire : silence, faux ordinateur, page web à la place, adresse qui change. */
class BadNetworkTest {
    private val held = HeldCertificate.Builder().commonName("localhost").build()
    private val open = ArrayList<AutoCloseable>()
    private val notes = ArrayList<String>()
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) { notes += text }
    }

    private fun server(certificate: HeldCertificate = held, answer: (RecordedRequest) -> MockResponse) =
        MockWebServer().apply {
            val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
            useHttps(tls.sslSocketFactory(), false)
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = answer(request)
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

    /** Un appareil qui prend l'adresse de l'ordinateur ne reçoit pas une seule demande, donc pas le mot de passe. */
    @Test fun anImpostorGetsNotEvenThePassword() = runBlocking {
        val s = server(HeldCertificate.Builder().commonName("localhost").build(), ::good)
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
        val stranger = server(HeldCertificate.Builder().commonName("localhost").build(), ::good)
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
}
