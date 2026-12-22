package org.temoin

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket

/** Un même ordinateur joignable à plusieurs adresses (Tailscale, Wi-Fi de la maison), comme après la lecture du QR code. */
class WebDavAddressesTest {
    private val cert = HeldCertificate.Builder().commonName("Témoin - ordinateur").build()
    private val here = InetAddress.getByName("127.0.0.1")
    private val opened = ArrayList<AutoCloseable>()
    @After fun close() = opened.forEach { runCatching { it.close() } }

    private fun server(c: HeldCertificate = cert, answer: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(201) }) = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(c).build().sslSocketFactory(), false)
        dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer(request).setHeader("X-Temoin-Assemble", "1") }
        start(here, 0); opened += AutoCloseable { shutdown() }
    }
    /** Adresse muette : la connexion s'ouvre, puis plus rien (réseau coupé sans prévenir). */
    private fun silent() = "https://127.0.0.1:${ServerSocket(0, 50, here).also { opened += it }.localPort}"
    /** Adresse qui mène au serveur [to] ; après [mute], elle accepte toujours les connexions mais se tait, comme un inconnu qui l'aurait prise. */
    private inner class Door(to: MockWebServer) {
        private val door = ServerSocket(0, 50, here); private val links = java.util.concurrent.CopyOnWriteArrayList<java.net.Socket>(); @Volatile private var muted = false
        val address = "https://127.0.0.1:${door.localPort}"
        init {
            opened += AutoCloseable { door.close(); links.forEach { it.close() } }
            kotlin.concurrent.thread(isDaemon = true) { runCatching { while (true) {
                val a = door.accept(); links += a; if (muted) continue
                val b = java.net.Socket(here, to.port); links += b
                for ((x, y) in listOf(a to b, b to a)) kotlin.concurrent.thread(isDaemon = true) { runCatching { x.getInputStream().copyTo(y.getOutputStream()) }; runCatching { y.close() } }
            } } }
        }
        fun mute() { muted = true; links.forEach { runCatching { it.close() } } }
    }
    private fun MockWebServer.address() = "https://127.0.0.1:$port"
    private fun MockWebServer.puts() = generateSequence { takeRequest(0, java.util.concurrent.TimeUnit.MILLISECONDS) }.filter { it.method == "PUT" }.map { it.path!!.substringAfterLast('/') }.toList()
    private fun pc(vararg bases: String) = WebDavClient(bases.toList(), "temoin", "secret", Tls.fingerprint(cert.certificate), id = "pc", label = "Ordinateur")
    private fun video(name: String) = File(createTempDir(), name).apply { writeText("vidéo $name") }
    private fun seconds(block: () -> Unit): Double { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1e9 }

    /** Redirection (portail Wi-Fi d'hôtel, page de connexion) : la vidéo n'est arrivée nulle part, il ne faut surtout pas la croire reçue. */
    @Test fun aRedirectIsNeverTakenForAReceivedVideo() {
        val s = server { if (it.path == "/connexion") MockResponse().setResponseCode(200) else MockResponse().setResponseCode(302).setHeader("Location", "/connexion") }
        val e = runCatching { pc(s.address()).put("Temoin/a.mp4", video("a.mp4")) }.exceptionOrNull()
        assertTrue("$e", e is HttpException && e.code == 302); assertTrue(pc(s.address()).test().startsWith("Échec"))
        assertTrue("dossier : pas davantage", runCatching { pc(s.address()).ensureDir("Temoin/x") }.exceptionOrNull() is HttpException)
    }

    /** Page web qui répond « 200 » à tout, sans rien garder. Un vrai serveur qui répond 200 est cru, une fois le fichier vérifié sur place. */
    @Test fun anAnswerThatIsNotWebDavIsVerified() {
        val stored = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val page = server { MockResponse().setResponseCode(200).setBody(if (it.method == "HEAD") "" else "<html>Connexion") }
        assertTrue(runCatching { pc(page.address()).put("Temoin/a.mp4", video("a.mp4")) }.exceptionOrNull()!!.message!!.contains("n'y est pas"))
        val real = server { r -> if (r.method == "PUT") { stored[r.path!!] = r.bodySize; MockResponse().setResponseCode(200) } else MockResponse().setResponseCode(200).setHeader("Content-Length", stored[r.path!!] ?: 0L) }
        pc(real.address()).put("Temoin/a.mp4", video("a.mp4"))
    }

    /** Dossier de réception changé ou vidé sur l'ordinateur : les dossiers déjà créés n'existent plus. */
    @Test fun missingFoldersAreCreatedAgain() {
        val folders = java.util.Collections.synchronizedSet(HashSet<String>())
        val s = server { r -> val p = r.path!!.trim('/'); val parent = p.substringBeforeLast('/', "")
            if (parent.isNotEmpty() && parent !in folders) MockResponse().setResponseCode(409)
            else if (r.method == "MKCOL") MockResponse().setResponseCode(if (folders.add(p)) 201 else 405) else MockResponse().setResponseCode(201) }
        val d = pc(s.address()); d.ensureDir("Temoin/prise/morceaux"); d.put("Temoin/prise/morceaux/a.mp4", video("a.mp4"))
        folders.clear()
        d.put("Temoin/prise/morceaux/b.mp4", video("b.mp4")); assertEquals(setOf("Temoin", "Temoin/prise", "Temoin/prise/morceaux"), folders.toSet())
        folders.clear(); d.ensureDir("Temoin/prise/version-legere"); assertTrue("Temoin/prise/version-legere" in folders)
    }

    @Test fun aSilentAddressDoesNotDelayTheOthers() {
        val good = server(); val d = pc(silent(), good.address())
        val first = seconds { d.put("Temoin/a.mp4", video("a.mp4")) }
        assertTrue("premier envoi en $first s", first < 3)
        val second = seconds { d.put("Temoin/b.mp4", video("b.mp4")) } // l'adresse qui a répondu est gardée
        assertTrue("deuxième envoi en $second s", second < 0.5)
        assertEquals(listOf("a.mp4", "b.mp4"), good.puts()); assertTrue(d.assembles)
    }

    @Test fun movesToAnotherAddressWhenTheCurrentOneDisappears() {
        val home = server(); val far = server(); val d = pc(home.address(), far.address())
        d.put("Temoin/a.mp4", video("a.mp4")); assertEquals(listOf("a.mp4"), home.puts())
        home.shutdown()
        val t = seconds { d.put("Temoin/b.mp4", video("b.mp4")) }
        assertTrue("reprise en $t s", t < 3); assertEquals(listOf("b.mp4"), far.puts())
    }

    /** Nouveau Wi-Fi, où un appareil inconnu a pris l'ancienne adresse de l'ordinateur, accepte la connexion et se tait : l'envoi continue ailleurs. */
    @Test fun aSilentDeviceAtTheOldAddressDoesNotBlockSending() {
        val home = server(); val door = Door(home); val far = server(); val d = pc(door.address, far.address())
        d.put("Temoin/a.mp4", video("a.mp4")); assertEquals(listOf("a.mp4"), home.puts()); door.mute()
        d.networkChanged(); val t = seconds { d.put("Temoin/b.mp4", video("b.mp4")) }
        assertTrue("reprise en $t s", t < 3); assertEquals(listOf("b.mp4"), far.puts())
    }

    /** Sorti de chez soi sans Tailscale : le conseil « ouvrez l'app Tailscale » dépend de la première adresse, pas de celle du Wi-Fi que l'on vient de quitter. */
    @Test fun awayFromHomeTheTailscaleAddressIsTheOneThatMatters() {
        val home = server(); val d = pc("https://localhost:1", home.address()); d.put("Temoin/a.mp4", video("a.mp4")); assertEquals("127.0.0.1", d.host)
        home.shutdown(); d.networkChanged(); assertTrue(runCatching { d.put("Temoin/b.mp4", video("b.mp4")) }.isFailure); assertEquals("localhost", d.host)
    }

    /** Antenne saturée juste après avoir quitté le Wi-Fi : aucune adresse ne répond en 4 s, mais la 4G passe, lentement. L'envoi doit finir par partir. */
    @Test fun aVerySlowNetworkStillGetsVideosThrough() {
        val home = server(); val far = server { MockResponse().setResponseCode(201).setHeadersDelay(4500, java.util.concurrent.TimeUnit.MILLISECONDS) }
        val d = pc(home.address(), far.address()); d.put("Temoin/a.mp4", video("a.mp4")); home.shutdown(); d.networkChanged()
        val tries = (1..3).indexOfFirst { runCatching { d.put("Temoin/b.mp4", video("b.mp4")) }.isSuccess }; assertTrue("jamais parti", tries in 0..1)
        d.put("Temoin/c.mp4", video("c.mp4")); assertEquals("l'adresse trouvée est gardée", listOf("b.mp4", "c.mp4"), far.puts().distinct())
    }

    /** Le même, sans changement de réseau : la présentation des certificats n'attend pas 90 s. */
    @Test fun aSilentHandshakeIsShort() {
        val before = Tls.HANDSHAKE_MS; Tls.HANDSHAKE_MS = 700
        try {
            val home = server(); val door = Door(home); val far = server(); val d = pc(door.address, far.address())
            d.put("Temoin/a.mp4", video("a.mp4")); assertEquals(listOf("a.mp4"), home.puts()); door.mute()
            val t = seconds { d.put("Temoin/b.mp4", video("b.mp4")) }; assertTrue("reprise en $t s", t < 6); assertEquals(listOf("b.mp4"), far.puts())
            // Une réponse lente, elle, garde l'attente normale.
            val slow = server { MockResponse().setResponseCode(201).setHeadersDelay(1500, java.util.concurrent.TimeUnit.MILLISECONDS) }; pc(slow.address()).put("Temoin/c.mp4", video("c.mp4"))
        } finally { Tls.HANDSHAKE_MS = before }
    }

    @Test fun anImpostorNeverReceivesAnything() {
        val impostor = server(HeldCertificate.Builder().commonName("Témoin - ordinateur").build()); val good = server()
        pc(impostor.address(), good.address()).put("Temoin/a.mp4", video("a.mp4"))
        assertEquals(listOf("a.mp4"), good.puts()); assertEquals(0, impostor.requestCount)
        // L'imposteur seul : rien ne part, et le message dit pourquoi.
        for (bases in listOf(listOf(impostor.address()), listOf(impostor.address(), "https://127.0.0.1:1"))) {
            val e = runCatching { pc(*bases.toTypedArray()).put("Temoin/b.mp4", video("b.mp4")) }.exceptionOrNull()!!
            assertTrue(UploadLoop.explain(e), UploadLoop.explain(e).contains("identité du serveur non reconnue"))
        }
        assertEquals(0, impostor.requestCount)
    }

    /** Disque de l'ordinateur plein : la vidéo n'est pas renvoyée en boucle pour rien (données mobiles), et repart dès qu'il y a de la place. */
    @Test fun aFullDiskIsAskedAboutInsteadOfBeingFlooded() {
        var full = true
        val s = server { r -> when { !full -> MockResponse().setResponseCode(201); r.method == "HEAD" -> MockResponse().setHeader("X-Temoin-Disque", "plein"); else -> MockResponse().setResponseCode(507) } }
        val d = pc(s.address())
        repeat(4) { val e = runCatching { d.put("Temoin/a.mp4", video("a.mp4")) }.exceptionOrNull() as HttpException; assertEquals(507, e.code); assertTrue(UploadLoop.explain(e).contains("disque plein")) }
        assertEquals("une seule vidéo envoyée pour rien", listOf("a.mp4"), s.puts())
        full = false; d.put("Temoin/a.mp4", video("a.mp4")); assertEquals(listOf("a.mp4"), s.puts())
    }

    @Test fun failuresAreExplainedInPlainWords() {
        assertTrue(UploadLoop.explain(HttpException(401, "x")).contains("mot de passe refusé"))
        assertTrue(UploadLoop.explain(java.net.UnknownHostException("x")).contains("pas de réseau"))
        assertTrue(UploadLoop.explain(java.net.SocketTimeoutException("x")).contains("ne répond pas"))
        assertTrue(UploadLoop.explain(javax.net.ssl.SSLHandshakeException("Remote host terminated the handshake")).contains("ne répond pas")) // coupure en pleine poignée de main : pas un imposteur
    }
}
