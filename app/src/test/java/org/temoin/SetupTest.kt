package org.temoin

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket

class NasFinderTest {
    @Test fun hostsCoverHomeNetworkWithoutThePhone() {
        val h = NasFinder.hosts("192.168.1.42", 24)
        assertEquals(253, h.size); assertTrue("192.168.1.1" in h && "192.168.1.254" in h); assertFalse("192.168.1.42" in h)
        assertEquals(253, NasFinder.hosts("10.0.5.9", 16).size)          // réseau plus grand : on reste sur 254 adresses
        assertTrue(NasFinder.hosts("10.0.5.9", 16).all { it.startsWith("10.0.5.") })
        assertEquals(5, NasFinder.hosts("192.168.1.130", 29).size)       // petit réseau : seulement ses adresses
    }

    @Test fun onlyWebDavServersAreProposed() {
        assertTrue(NasFinder.looksLikeWebDav(207, false)); assertTrue(NasFinder.looksLikeWebDav(401, false)); assertTrue(NasFinder.looksLikeWebDav(200, true))
        assertFalse(NasFinder.looksLikeWebDav(200, false)); assertFalse(NasFinder.looksLikeWebDav(404, false))
    }
}

class MultiAddressTest {
    private val file = File.createTempFile("seg", ".mp4").apply { writeText("video") }

    @Test fun fallsBackToTheAddressThatAnswersAndRemembersIt() {
        val dead = ServerSocket(0).use { it.localPort } // port fermé : comme Tailscale éteint
        val srv = MockWebServer(); repeat(4) { srv.enqueue(MockResponse().setResponseCode(201)) }; srv.start()
        val c = WebDavClient(listOf("http://127.0.0.1:$dead", "http://127.0.0.1:${srv.port}"), "u", "p", id = "pc", label = "Ordinateur")
        c.put("Temoin/a.mp4", file)
        // Une nouvelle instance (l'envoi en crée une à chaque tour) va directement à la bonne adresse.
        WebDavClient(listOf("http://127.0.0.1:$dead", "http://127.0.0.1:${srv.port}"), "u", "p", id = "pc", label = "Ordinateur").put("Temoin/b.mp4", file)
        assertEquals(listOf("HEAD", "PUT", "PUT"), List(srv.requestCount) { srv.takeRequest().method }) // une seule recherche d'adresse
        srv.shutdown()
    }

    @Test fun serverRefusalIsNotRetriedElsewhere() {
        val srv = MockWebServer(); srv.enqueue(MockResponse()); srv.enqueue(MockResponse().setResponseCode(403)); srv.start()
        val dead = ServerSocket(0).use { it.localPort }
        val c = WebDavClient(listOf("http://127.0.0.1:${srv.port}", "http://127.0.0.1:$dead"), "u", "p", id = "pc", label = "Ordinateur")
        val e = assertThrows(HttpException::class.java) { c.put("Temoin/a.mp4", file) }
        assertEquals(403, e.code); assertEquals(2, srv.requestCount) // recherche de l'adresse, puis un seul envoi
        srv.shutdown()
    }
}
