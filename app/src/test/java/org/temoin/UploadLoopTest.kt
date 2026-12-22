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
    private fun env(d: () -> Destination, live: () -> String?) = object : UploadLoop.Env {
        override fun destination(id: String) = d()
        override fun metered() = false
        override val fullOnMobile = true
        override val encrypt = false
        override fun live(): String? = live()
        override fun sent(f: File, d: Destination) {}
        override fun message(d: Destination, text: String?) { messages += text }
    }
    private fun run(put: (String) -> Unit, live: () -> String? = { null }, until: () -> Boolean) = runBlocking(Dispatchers.IO) {
        val d = object : Destination {
            override val id = "pc"; override val label = "Ordinateur"
            override fun put(remotePath: String, file: File) { put(remotePath.removePrefix("Temoin/$S/")); sent += remotePath.removePrefix("Temoin/$S/") }
            override fun test() = ""
        }
        val job = launch { UploadLoop(root, env({ d }, live)).run("pc", Channel(Channel.CONFLATED)) }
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

    /** Le manifeste est réécrit pendant la prise : ce qui part est une version entière, jamais la taille de l'une et le contenu de l'autre. */
    @Test fun aManifestRewrittenWhileSendingStaysWhole() {
        val m = File(root, "manifest.json").apply { writeText("""{"segments":[1]}""") }; val body = FileBody(m, "application/json") { false }
        File(root, "n").apply { writeText("""{"segments":[1,2,3,4,5]}""") }.renameTo(m)
        val out = okio.Buffer(); body.writeTo(out); assertEquals(body.contentLength(), out.size); assertEquals("""{"segments":[1]}""", out.readUtf8())
    }

    /** Un manifeste que le serveur refuse (erreur 500), ou trop gros pour un réseau très lent, ne retient pas la version légère derrière lui. */
    @Test fun aFailingManifestDoesNotHoldBackTheLightVersion() {
        recording(*(1..12).map { "version-legere/seg_%06d.mp4".format(it) }.toTypedArray(), "manifest.json", "version-legere/manifest.json")
        val t0 = System.nanoTime(); run({ if ("manifest" in it) throw HttpException(500, "erreur") }, live = { S }) { sent.size == 12 }
        assertEquals(12, sent.toSet().size); val s = (System.nanoTime() - t0) / 1e9; assertTrue("$s s pour 12 morceaux", s < 14)
    }

    /** Réseau à peine plus rapide que la vidéo : les gros morceaux d'hier ne passent pas devant ceux de la prise en cours. */
    @Test fun oldLargePiecesWaitWhenTheNetworkIsSlow() {
        val old = File(root, "2026-12-20_09-00-00/morceaux").apply { mkdirs() }; for (i in 1..3) File(old, "seg_00000$i.mp4").writeBytes(ByteArray(400_000))
        recording("morceaux/seg_000001.mp4"); File(root, "$S/morceaux/seg_000001.mp4").writeBytes(ByteArray(50_000)) // 50 Ko en 0,5 s : 100 Ko/s
        val live = java.util.concurrent.atomic.AtomicReference<String?>(S); var t = 0L
        run({ if (it.startsWith("morceaux")) Thread.sleep(500) }, live = { live.get() }) {
            if (sent.size == 1 && t == 0L) t = System.nanoTime()
            if (t != 0L && System.nanoTime() - t > 1_500_000_000L && live.get() != null) { assertEquals(listOf("morceaux/seg_000001.mp4"), sent.toList()); live.set(null) }
            sent.size == 4 && live.get() == null
        }
    }

    /** File arrêtée puis relancée : l'envoi en route est abandonné, pour ne pas partir deux fois. */
    @Test fun aStoppedQueueAbandonsItsTransfer() {
        recording("morceaux/seg_000001.mp4"); val asked = CountDownLatch(1); val answer = java.util.concurrent.atomic.AtomicBoolean()
        val d = object : Destination { override val id = "pc"; override val label = "Ordinateur"; override fun test() = ""; override fun put(remotePath: String, file: File) = error("sans arrêt possible")
            override fun put(remotePath: String, file: File, stop: () -> Boolean) { asked.countDown(); val end = System.nanoTime() + 5_000_000_000L; while (System.nanoTime() < end) { if (stop()) { answer.set(true); throw Yielded() }; Thread.sleep(10) } } }
        runBlocking(Dispatchers.IO) { val job = launch { UploadLoop(root, env({ d }) { null }).run("pc", Channel(Channel.CONFLATED)) }; asked.await(5, TimeUnit.SECONDS); job.cancel(); job.join() }
        assertTrue(answer.get())
    }

    @Test fun pieceNamesNeverUseLocalDigits() {
        val before = java.util.Locale.getDefault()
        try { for (l in listOf("ar-EG", "fa-IR", "ne-NP", "fr-FR")) { java.util.Locale.setDefault(java.util.Locale.forLanguageTag(l)); assertEquals("seg_000003.mp4", SegmentMuxer.pieceName(3)) } } finally { java.util.Locale.setDefault(before) }
    }

    /** Des dizaines d'heures en attente : la liste s'arrête dès qu'il y a de quoi envoyer, la prise en cours d'abord. */
    @Test fun aHugeBacklogIsNotReadEntirely() {
        for (d in 10..19) for (i in 1..30) File(root, "2026-12-${d}_09-00-00/morceaux/seg_%06d.mp4".format(i)).apply { parentFile!!.mkdirs(); writeText("x") }
        recording("morceaux/seg_000001.mp4"); val l = UploadPlan.pending(root, "pc", false, true, live = S, big = true, enough = 50)
        assertEquals(61, l.size); assertTrue(S in l[0].path); assertEquals(301, UploadPlan.pending(root, "pc", false, true, live = S).size)
    }

    /** Coupure pendant une prise, d'anciennes vidéos encore en attente : au retour du réseau, la prise en cours part d'abord. */
    @Test fun afterAnOutageTheLiveRecordingGoesFirst() {
        for (i in 1..40) File(root, "2026-12-20_09-00-00/version-legere/seg_%06d.mp4".format(i)).apply { parentFile!!.mkdirs(); writeText("x") }
        recording(*(1..6).map { "version-legere/seg_%06d.mp4".format(it) }.toTypedArray())
        val back = System.nanoTime() + 9_000_000_000L; val all = Collections.synchronizedList(ArrayList<String>())
        val d = object : Destination { override val id = "pc"; override val label = "Ordinateur"; override fun test() = ""
            override fun put(remotePath: String, file: File) { if (System.nanoTime() < back) throw IOException("coupé"); Thread.sleep(50); all += remotePath } }
        runBlocking(Dispatchers.IO) {
            val job = launch { UploadLoop(root, env({ d }) { S }).run("pc", Channel(Channel.CONFLATED)) }
            withTimeout(30_000) { while (all.count { S in it } < 6) delay(20) }; job.cancel()
        }
        val before = all.toList().let { l -> l.take(l.indexOfLast { S in it }).count { S !in it } }; assertTrue("$before anciens fichiers passés avant", before <= 1)
    }

    /** Un serveur qui reçoit tout puis refuse (disque plein) n'est pas un envoi qui avance. */
    @Test fun refusedBytesAreNotProgress() {
        val f = File(root, "seg_000001.mp4").apply { writeBytes(ByteArray(300_000)) }; val before = FileBody.moved.get()
        val body = FileBody(f, "video/mp4") { false }
        runCatching { FileBody.counted { body.writeTo(okio.Buffer()); throw HttpException(507, "plein") } }; assertEquals(before, FileBody.moved.get())
        FileBody.counted { body.writeTo(okio.Buffer()) }; assertEquals(before + 300_000, FileBody.moved.get())
    }
}
