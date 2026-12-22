package org.temoin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class UploadLoopTest {
    private val S = "2026-12-21_10-00-00"
    private val root = createTempDir()
    private val sent = Collections.synchronizedList(ArrayList<String>())
    private val messages = Collections.synchronizedList(ArrayList<String?>())

    private fun recording(vararg files: String) = files.forEach { File(root, "$S/$it").apply { parentFile!!.mkdirs(); writeText(it) } }

    /** Fait tourner la vraie boucle d'envoi vers une destination simulée, jusqu'à ce que [until] soit vrai. */
    private fun run(put: (String) -> Unit, until: () -> Boolean) = runBlocking(Dispatchers.IO) {
        val d = object : Destination {
            override val id = "pc"; override val label = "Ordinateur"
            override fun put(remotePath: String, file: File) { put(remotePath.removePrefix("Temoin/$S/")); sent += remotePath.removePrefix("Temoin/$S/") }
            override fun test() = ""
        }
        val job = launch { UploadLoop(root, object : UploadLoop.Env {
            override fun destination(id: String) = d
            override fun metered() = false
            override val fullOnMobile = true
            override val encrypt = false
            override fun live(): String? = null
            override fun sent(f: File, d: Destination) {}
            override fun message(d: Destination, text: String?) { messages += text }
        }).run("pc", Channel(Channel.CONFLATED)) }
        try { withTimeout(20_000) { while (!until()) delay(20) } } finally { job.cancel() }
    }

    /** La version légère (celle qui sauve l'essentiel) n'attend jamais derrière un gros morceau HD qui traîne. */
    @Test fun aStuckLargeFileNeverDelaysTheLightVersion() {
        recording("morceaux/seg_000001.mp4", "version-legere/seg_000001.mp4", "version-legere/seg_000002.mp4", "manifest.json")
        val release = CountDownLatch(1)
        run({ if (it.startsWith("morceaux")) release.await(30, TimeUnit.SECONDS) }) { (sent.size == 3).also { if (it) release.countDown() } }
        assertEquals(setOf("version-legere/seg_000001.mp4", "version-legere/seg_000002.mp4", "manifest.json"), sent.take(3).toSet())
    }

    /** Le fichier complet d'hier (plusieurs Go) part vers le NAS quand une prise commence : il s'arrête aussitôt, la prise passe, puis il repart en entier. */
    @Test fun aNewRecordingInterruptsALargeOldFile() {
        val old = "2026-12-20_09-00-00"; val live = java.util.concurrent.atomic.AtomicReference<String?>(null); val received = Collections.synchronizedList(ArrayList<String>())
        File(root, "$old/$old.mp4").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(120 * 8_192)) }
        val server = okhttp3.mockwebserver.MockWebServer().apply { dispatcher = object : okhttp3.mockwebserver.Dispatcher() { override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
            // Un envoi coupé en route n'est pas un fichier reçu (ce serveur d'essai ne fait pas la différence tout seul).
            if (request.method == "PUT" && request.bodySize == request.getHeader("Content-Length")!!.toLong()) received += request.path!!.substringAfterLast('/')
            return okhttp3.mockwebserver.MockResponse().setResponseCode(201) } }; start() }
        // Lent : 8 Ko toutes les 20 ms, soit 2,4 s pour le gros fichier s'il n'était pas interrompu.
        val d = object : Destination by WebDavClient(server.url("/").toString().trimEnd('/'), "", "") {
            private val inner = WebDavClient(server.url("/").toString().trimEnd('/'), "", "")
            override fun put(remotePath: String, file: File) = inner.put(remotePath, file)
            override fun put(remotePath: String, file: File, stop: () -> Boolean) = inner.put(remotePath, file) { Thread.sleep(20); stop() }
        }
        runBlocking(Dispatchers.IO) {
            val job = launch { UploadLoop(root, object : UploadLoop.Env {
                override fun destination(id: String): Destination = d
                override fun metered() = false
                override val fullOnMobile = true
                override val encrypt = false
                override fun live() = live.get()
                override fun sent(f: File, d: Destination) {}
                override fun message(d: Destination, text: String?) { messages += text }
            }).run("webdav", Channel(Channel.CONFLATED)) }
            try {
                delay(700); recording("morceaux/seg_000001.mp4"); live.set(S)
                val t = System.nanoTime(); withTimeout(10_000) { while (received.isEmpty()) delay(10) }
                assertEquals("seg_000001.mp4", received.first()); assertTrue((System.nanoTime() - t) / 1e9 < 2.0)
                delay(500); assertEquals(listOf("seg_000001.mp4"), received.toList()) // toujours en train de filmer : l'ancien attend
                live.set(null); withTimeout(15_000) { while (received.size < 2) delay(20) }
                assertEquals(listOf("seg_000001.mp4", "$old.mp4"), received.toList()); assertTrue(messages.all { it == null }) // rien d'anormal à signaler
            } finally { job.cancel(); server.shutdown() }
        }
    }

    @Test fun aRefusedFileDoesNotBlockTheOthers() {
        recording("version-legere/seg_000001.mp4", "version-legere/seg_000002.mp4", "version-legere/seg_000003.mp4")
        run({ if (it.endsWith("1.mp4")) throw HttpException(413, "trop gros") }) { sent.size == 2 && messages.any { it != null } }
        assertEquals(listOf("version-legere/seg_000002.mp4", "version-legere/seg_000003.mp4"), sent.toList())
        assertTrue(messages.last { it != null }!!.contains("seg_000001.mp4 refusé"))
    }

    /** Coupure : l'utilisateur est prévenu en clair, tout repart seul, et le message disparaît. */
    @Test fun everythingResumesAfterAnOutage() {
        recording("version-legere/seg_000001.mp4", "version-legere/seg_000002.mp4", "morceaux/seg_000001.mp4")
        val back = System.nanoTime() + 2_500_000_000L
        run({ if (System.nanoTime() < back) throw IOException("coupé") }) { sent.size == 3 && messages.last() == null }
        assertTrue(messages.any { it != null && "ne répond pas" in it && "Rien n'est perdu" in it })
        assertEquals(0, UploadPlan.pending(root, "pc", metered = false, fullOnMobile = true).size)
    }
}
