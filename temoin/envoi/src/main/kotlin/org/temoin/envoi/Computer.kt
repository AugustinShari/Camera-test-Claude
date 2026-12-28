package org.temoin.envoi

import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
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
    val id = id(code)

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
        if (there != Answer.Kept) return there
        val a = send("$ROOT/$TEST_FILE", Content.of("Témoin".toByteArray()))
        return if (a is Answer.Refused) Answer.Busy(a.code) else a // il n'a rien de spécial : tout serait refusé
    }

    /** Dépose [content] à [path]. [Answer.Kept] : reçu en entier et écrit sur le disque de l'ordinateur. */
    suspend fun send(path: String, content: Content): Answer {
        // Disque plein : prendre des nouvelles plutôt que d'envoyer toute la vidéo pour rien.
        if (full) ask().let { if (it != Answer.Kept) return it }
        val first = deposit(path, content)
        if (!first.nowhere) return first
        // Dossier disparu là-bas (vidé, ou un autre a été choisi) : tout recréer, une fois.
        folders.clear()
        // Il ne se crée même pas : disque débranché. Aucun fichier n'est en faute, et rien n'arrive.
        return deposit(path, content).let { if (it.nowhere) Answer.Busy(409) else it }
    }

    private suspend fun deposit(path: String, content: Content): Answer {
        makeFolders(path.substringBeforeLast('/')).let { if (it != Answer.Kept) return it }
        return put(path, content)
    }

    /** Le dossier où ranger n'est pas là. */
    private val Answer.nowhere get() = this == Answer.Refused(404) || this == Answer.Refused(409)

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
            val take = folder.substringAfter('/', "").takeIf { it.isNotEmpty() && '/' !in it }
            if (take != null) presence(take, client).let { (answer, there) ->
                if (answer != Answer.Kept) return answer
                // Avant de recréer : après, coupure ou application tuée, plus rien ne dirait que le début n'y est plus.
                // Restée dans un dossier d'avant : dans le nouveau, elle doit arriver depuis le début.
                if (there == Place.NOWHERE || there == Place.ELSEWHERE) absent(take)
            }
            val a = route.on { base ->
                client.newCall(request(base, "$folder/").method("MKCOL", null).build())
                    .reply { r ->
                        if (r.code == 201 && take != null) created = take to created.second + 1
                        r.answer(r.code == 201 || r.code == 405) // 405 : il existe déjà
                    }
            }
            if (a != Answer.Kept) return a
            folders += folder
        }
        return Answer.Kept
    }

    /** Cette prise n'est pas là-bas : rien de ce qui en avait été confirmé ne vaut encore. */
    @Volatile internal var absent: (String) -> Unit = {}

    /** Dernière prise dont le dossier a été créé là-bas, et leur nombre. Pour un logiciel d'avant la version 1.4.0. */
    @Volatile internal var created: Pair<String, Int> = "" to 0
        private set

    /** L'ordinateur a-t-il encore cette prise ? Null : il ne sait pas répondre, ou n'a pas répondu. */
    suspend fun holds(take: String): Boolean? = presence(take, asker).second?.let { it != Place.NOWHERE }

    /** Où est une prise là-bas : son dossier de réception, un autre choisi avant lui, ou nulle part. */
    private enum class Place { HERE, ELSEWHERE, NOWHERE }

    /** [by] : avant un envoi, aussi patient que lui ; sinon, réseau très lent, plus rien ne partirait. */
    private suspend fun presence(take: String, by: OkHttpClient): Pair<Answer, Place?> {
        var found: Place? = null
        val a = route.on { base ->
            by.newCall(request(base, "$ROOT/$take/").head().build()).reply { r ->
                r.noticeKey?.let { noticeKey = it }
                found = when (r.take) {
                    "gardee" -> Place.HERE
                    "ailleurs" -> Place.ELSEWHERE
                    "absente" -> Place.NOWHERE
                    else -> null // logiciel d'avant la version 1.4.0
                }
                r.answer(r.code == 200)
            }
        }
        return a to found.takeIf { a == Answer.Kept }
    }

    /**
     * « Ce téléphone n'a plus cette prise. » Ne crée aucun dossier. Vrai si c'est dit, ou s'il n'y a rien à dire : la
     * prise n'est pas là-bas. Son disque est peut-être seulement débranché : ce sera alors à redire. Un logiciel
     * d'avant la version 1.5.0, sans clé d'avis, ne sait pas faire la différence.
     */
    suspend fun tellGone(take: String): Boolean {
        val a = put("$ROOT/$take/$GONE", Content.of(ByteArray(0)))
        if (a !is Answer.Refused) return a == Answer.Kept
        val (answer, there) = presence(take, asker)
        if (there != null) return there != Place.HERE
        return answer == Answer.Kept && noticeKey == null
    }

    /** Où le prévenir, lui dit le téléphone. L'ordinateur la range dans ses réglages, pas avec les vidéos. */
    suspend fun tellAddress(address: ByteArray): Answer = put("$ROOT/$NOTICE_ADDRESS", Content.of(address))

    companion object {
        private const val NOTICE_ADDRESS = "avis-telephone.json"
        private const val GONE = "retiree-du-telephone.txt"

        /** D'après son identité, qui ne change pas quand son adresse ou son mot de passe change. */
        fun id(code: PairingCode) = code.fingerprint.replace(":", "").lowercase().take(16)

        /** Seul dossier de l'ordinateur où le téléphone peut écrire. */
        const val ROOT = "Temoin"
        private const val TEST_FILE = "test-connexion.txt"
    }
}
