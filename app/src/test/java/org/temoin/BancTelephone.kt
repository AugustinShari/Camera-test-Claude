package org.temoin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Banc d'essai réseau : joue le rôle du téléphone avec le VRAI code d'envoi de l'app (UploadLoop, WebDavClient, ProofChain).
 * Un morceau HD et un morceau léger « sortent de la caméra » à cadence réelle ; on mesure quand chacun est confirmé par l'ordinateur.
 *
 * Arguments : clé=valeur — code (appairage), hd, leger (dossiers de morceaux), travail, prise, morceaux, secondes, envoihd (oui/non),
 * chiffre (clé publique age), signal (fichier : sa date change quand le « téléphone » change de réseau), attente (s), bilan (fichier).
 */
object BancTelephone {
    /** Pose sur une connexion les mêmes réglages système que l'app sur Android (voir Tls.watch et outils/banc/veille.c). */
    @JvmStatic private external fun veille(fd: Int, deadMs: Int): Int

    private fun watchLikeAndroid() {
        System.loadLibrary("veille")
        val impl = java.net.Socket::class.java.getDeclaredMethod("getImpl").apply { isAccessible = true }
        val fd = java.net.SocketImpl::class.java.getDeclaredMethod("getFileDescriptor").apply { isAccessible = true }
        val num = java.io.FileDescriptor::class.java.getDeclaredField("fd").apply { isAccessible = true }
        Tls.watch = { s, ms -> s.tcpNoDelay = true; s.keepAlive = true; check(veille(num.getInt(fd.invoke(impl.invoke(s))), ms) == 0) { "réglage refusé" } }
        java.net.Socket().use { Tls.watch(it, 7_000) } // échoue tout de suite si le réglage ne marche pas
    }

    @JvmStatic fun main(args: Array<String>) {
        val a = args.associate { it.substringBefore('=') to it.substringAfter('=') }
        if (a["veille"] == "non") Tls.watch = { _, _ -> } else watchLikeAndroid() // « non » : pour mesurer ce que la surveillance apporte
        val code = PairingCode.parse(File(a.getValue("code")).readText().trim())!!
        val hd = File(a.getValue("hd")).listFiles()!!.sortedBy { it.name }; val light = File(a.getValue("leger")).listFiles()!!.sortedBy { it.name }
        val n = a.getValue("morceaux").toInt(); val seg = a.getValue("secondes").toDouble(); val name = a.getValue("prise")
        val root = File(a.getValue("travail")); val dir = File(root, name); val sendHd = a["envoihd"] != "non"
        val key = a["chiffre"]?.let { Age.parseRecipient(it) }
        val segDir = File(dir, "morceaux").apply { mkdirs() }; val lightDir = File(dir, "version-legere").apply { mkdirs() }
        val chain = ProofChain(dir, name, key != null, "full"); val lightChain = ProofChain(lightDir, name, key != null, "light")
        val made = ConcurrentHashMap<String, Long>(); val sent = ConcurrentHashMap<String, Long>(); val messages = java.util.Collections.synchronizedList(ArrayList<String>())
        var live = true
        val pc = WebDavClient(code.urls, code.user, code.password, code.fingerprint, id = "pc", label = "Ordinateur")
        val loop = UploadLoop(root, object : UploadLoop.Env {
            override fun destination(id: String): Destination = pc
            override fun metered() = !sendHd
            override val fullOnMobile = sendHd
            override val encrypt = key != null
            override fun live() = if (live) name else null
            override fun sent(f: File, d: Destination) { sent.putIfAbsent(f.relativeTo(dir).invariantSeparatorsPath, System.currentTimeMillis()) }
            override fun message(d: Destination, text: String?) { if (text != null && messages.lastOrNull()?.substringAfter(' ') != text) messages += "${System.currentTimeMillis()} $text" }
        })
        fun produce(src: File, to: File, i: Int, c: ProofChain) {
            val f = File(to, "seg_%06d.mp4".format(i + 1)); val part = File(f.path + ".part"); src.copyTo(part, overwrite = true); part.renameTo(f)
            made[f.relativeTo(dir).invariantSeparatorsPath + if (key != null) ".age" else ""] = System.currentTimeMillis()
            c.add(f, (i * seg * 1e6).toLong(), (seg * 1e6).toLong() - 33_333)
            if (key != null) { val enc = File(f.path + ".age"); val tmp = File(enc.path + ".part"); Age.encryptFile(f, tmp, listOf(key)); tmp.renameTo(enc) }
        }
        var stoppedAt = 0L; var drained = false
        runBlocking(Dispatchers.IO) {
            val wake = Channel<Unit>(Channel.CONFLATED)
            val job = launch { loop.run("pc", wake) }
            val signal = a["signal"]?.let { File(it) }
            val watch = launch { var last = signal?.lastModified() ?: 0; while (true) { delay(200); val m = signal?.lastModified() ?: 0; if (m != last) { last = m; pc.networkChanged(); wake.trySend(Unit) } } }
            println("départ"); val t0 = System.nanoTime()
            for (i in 0 until n) {
                val due = t0 + ((i + 1) * seg * 1e9).toLong(); delay(((due - System.nanoTime()) / 1_000_000).coerceAtLeast(0))
                produce(light[i % light.size], lightDir, i, lightChain); wake.trySend(Unit)
                produce(hd[i % hd.size], segDir, i, chain); wake.trySend(Unit)
            }
            chain.finish(); lightChain.finish(); live = false; stoppedAt = System.currentTimeMillis(); wake.trySend(Unit)
            println("fin de prise")
            val limit = System.nanoTime() + (a["attente"]?.toLong() ?: 60) * 1_000_000_000
            while (System.nanoTime() < limit) { if (UploadPlan.pending(root, "pc", !sendHd, sendHd, key != null, null, pc.assembles).isEmpty()) { drained = true; break }; delay(100) }
            job.cancelAndJoin(); watch.cancelAndJoin()
        }
        fun stats(prefix: String): JSONObject {
            val lat = made.filterKeys { it.startsWith(prefix) }.mapNotNull { (k, t) -> sent[k]?.let { (it - t) / 1000.0 } }.sorted()
            return JSONObject().put("produits", made.keys.count { it.startsWith(prefix) }).put("recus", lat.size)
                .put("median", lat.getOrNull(lat.size / 2) ?: -1).put("p95", lat.getOrNull((lat.size * 95 / 100).coerceAtMost(lat.size - 1)) ?: -1).put("max", lat.lastOrNull() ?: -1)
        }
        val j = JSONObject().put("leger", stats("version-legere/")).put("hd", stats("morceaux/")).put("toutArrive", drained).put("assemble", pc.assembles).put("adresse", pc.host)
            .put("confirmes", JSONArray(sent.filterKeys { it.startsWith("version-legere/seg_") }.values.sorted())).put("confirmesHd", JSONArray(sent.filterKeys { it.startsWith("morceaux/") }.values.sorted()))
            .put("apresArret", if (drained) (System.currentTimeMillis() - stoppedAt) / 1000.0 else -1).put("messages", JSONArray(messages.toList()))
        File(a.getValue("bilan")).writeText(j.toString()); println(j.toString()); System.exit(if (drained) 0 else 3)
    }
}
