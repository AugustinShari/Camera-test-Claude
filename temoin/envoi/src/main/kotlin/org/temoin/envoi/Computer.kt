package org.temoin.envoi

import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer
import org.temoin.PairingCode
import org.temoin.contrat.Journal
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong

/** Ce qui part : un fichier entier, ou un contenu déjà lu, qui ne peut donc plus changer en route. */
class Content private constructor(private val body: RequestBody) {
    val size get() = body.contentLength()

    /** Le même, en annonçant chaque paquet qui part : un gros fichier avance, même s'il est long à finir. */
    internal fun counted(onSent: (Long) -> Unit) = object : RequestBody() {
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun writeTo(sink: BufferedSink) {
            val counter = object : ForwardingSink(sink) {
                override fun write(source: Buffer, byteCount: Long) {
                    super.write(source, byteCount)
                    onSent(byteCount)
                }
            }.buffer()
            body.writeTo(counter)
            counter.flush()
        }
    }

    companion object {
        fun of(file: File) = Content(file.asRequestBody("video/mp4".toMediaType()))
        fun of(bytes: ByteArray) = Content(bytes.toRequestBody("application/json".toMediaType()))
    }
}

/** L'ordinateur relié, vu du téléphone : on ne peut qu'y ajouter (docs/ECHANGE.md). */
class Computer(code: PairingCode, journal: Journal, tuner: SocketTuner) {
    /** Le distingue d'un autre ordinateur, sans rien dévoiler de lui. */
    val id = code.fingerprint.replace(":", "").lowercase().take(16)

    private val client = PinnedClient.build(code.fingerprint, tuner)
    private val asker = client.newBuilder().callTimeout(java.time.Duration.ofSeconds(6)).build()
    private val identity = Credentials.basic(code.user, code.password, Charsets.UTF_8)
    private val route = Route(code.urls.filter { it.toHttpUrlOrNull() != null }, journal) { base ->
        asker.newCall(request(base, "").head().build()).reply { it.answer(it.code == 200) }
    }

    /** Dossiers que l'ordinateur a déjà. */
    private val folders = Collections.synchronizedSet(HashSet<String>())
    @Volatile private var full = false

    /** Clé de ses avis (docs/ECHANGE.md, partie 9), d'après sa dernière réponse. Null avant sa version 1.5.0. */
    @Volatile internal var noticeKey: String? = null
        private set

    private fun request(base: String, path: String) =
        Request.Builder().url("$base/$path").header("Authorization", identity)

    private val sent = AtomicLong()

    /** Octets partis depuis l'ouverture, fichiers pas encore finis compris : dit si l'envoi avance. */
    val sentBytes: Long get() = sent.get()

    /** Le téléphone vient de changer de réseau : les connexions ouvertes sur l'ancien ne valent plus rien. */
    fun networkChanged() {
        route.doubt()
        client.connectionPool.evictAll()
    }

    /** Est-il là, est-ce bien lui, et a-t-il de la place ? Rien n'est écrit. */
    suspend fun ask(): Answer = route.on { base ->
        asker.newCall(request(base, "").head().build()).reply { r ->
            full = r.diskFull
            r.noticeKey?.let { noticeKey = it }
            if (r.diskFull) Answer.Full else r.answer(r.code == 200)
        }
    }

    /** « Vérifier » : comme [ask], et il garde bien ce qu'on lui envoie. */
    suspend fun check(): Answer {
        val there = ask()
        return if (there != Answer.Kept) there else send("$ROOT/$TEST_FILE", Content.of("Témoin".toByteArray()))
    }

    /** Dépose [content] à [path]. [Answer.Kept] : reçu en entier et écrit sur le disque de l'ordinateur. */
    suspend fun send(path: String, content: Content): Answer {
        // Disque plein : prendre des nouvelles plutôt que d'envoyer toute la vidéo pour rien.
        if (full) ask().let { if (it != Answer.Kept) return it }
        val folder = path.substringBeforeLast('/')
        makeFolders(folder).let { if (it != Answer.Kept) return it }
        val first = put(path, content)
        if (first != Answer.Refused(404) && first != Answer.Refused(409)) return first
        // Dossier disparu là-bas (vidé, ou un autre a été choisi) : tout recréer, une fois.
        folders.clear()
        makeFolders(folder).let { if (it != Answer.Kept) return it }
        return put(path, content)
    }

    /** Seuls 201 et 204 prouvent l'arrivée : un « 200 » peut venir d'une page web qui n'a rien gardé. */
    private suspend fun put(path: String, content: Content) = route.on { base ->
        client.newCall(request(base, path).put(content.counted(sent::addAndGet)).build()).reply { r ->
            r.answer(r.code == 201 || r.code == 204).also { full = it == Answer.Full }
        }
    }

    private suspend fun makeFolders(path: String): Answer {
        val parts = path.split('/')
        for (folder in parts.indices.map { parts.take(it + 1).joinToString("/") }) {
            if (folder in folders) continue
            val a = route.on { base ->
                client.newCall(request(base, "$folder/").method("MKCOL", null).build())
                    .reply { r ->
                        val take = folder.count { it == '/' } == 1
                        if (r.code == 201 && take) created = folder.substringAfter('/') to created.second + 1
                        r.answer(r.code == 201 || r.code == 405) // 405 : il existe déjà
                    }
            }
            if (a != Answer.Kept) return a
            folders += folder
        }
        return Answer.Kept
    }

    /** Dernière prise dont le dossier a été créé là-bas (elle est nouvelle, ou tout y a disparu), et leur nombre. */
    @Volatile internal var created: Pair<String, Int> = "" to 0
        private set

    /** L'ordinateur a-t-il encore cette prise ? Null : il ne sait pas répondre, ou n'a pas répondu. */
    suspend fun holds(take: String): Boolean? {
        var found: Boolean? = null
        val a = route.on { base ->
            asker.newCall(request(base, "$ROOT/$take/").head().build()).reply { r ->
                found = when (r.take) {
                    "gardee" -> true
                    "absente" -> false
                    else -> null // logiciel d'avant la version 1.4.0
                }
                r.answer(r.code == 200)
            }
        }
        return if (a == Answer.Kept) found else null
    }

    /** « Ce téléphone n'a plus cette prise. » Ne crée aucun dossier : sans la prise là-bas, il n'y a rien à dire. */
    suspend fun tellGone(take: String): Answer = put("$ROOT/$take/$GONE", Content.of(ByteArray(0)))

    /** Où le prévenir, lui dit le téléphone. L'ordinateur la range dans ses réglages, pas avec les vidéos. */
    suspend fun tellAddress(address: ByteArray): Answer = put("$ROOT/$NOTICE_ADDRESS", Content.of(address))

    companion object {
        private const val NOTICE_ADDRESS = "avis-telephone.json"
        private const val GONE = "retiree-du-telephone.txt"

        /** Seul dossier de l'ordinateur où le téléphone peut écrire. */
        const val ROOT = "Temoin"
        private const val TEST_FILE = "test-connexion.txt"
    }
}
