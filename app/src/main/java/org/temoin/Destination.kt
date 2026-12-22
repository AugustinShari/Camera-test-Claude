package org.temoin

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException

/** Réponse HTTP d'erreur. « Définitive » : réessayer tout de suite ne servirait à rien (sauf 401, 408, 429). */
class HttpException(val code: Int, message: String) : IOException(message) {
    val permanent get() = code in 400..499 && code !in listOf(401, 408, 429)
}

/** Envoi laissé de côté : une prise commence, elle passe devant. */
class Yielded : IOException("une prise est en cours")

/** Le serveur a répondu, mais rien ne prouve qu'il a gardé le fichier. */
class NotKeptException(message: String) : IOException(message)

/**
 * Fichier envoyé en flux (jamais en entier en mémoire), abandonné dès que [stop] devient vrai.
 *
 * Les manifestes, eux, sont lus d'un coup à la création : l'app les réécrit pendant la prise. Sur un réseau lent, la taille annoncée était
 * celle d'avant et le contenu celui d'après : l'ordinateur recevait un manifeste tronqué, et la suite de la connexion devenait illisible.
 */
class FileBody(private val file: File, private val type: String, private val stop: () -> Boolean) : RequestBody() {
    private val bytes = if (file.name.endsWith(".json") || file.name.endsWith(".tsr")) file.readBytes() else null
    private val length = bytes?.size?.toLong() ?: file.length()
    val sha256: String get() = java.security.MessageDigest.getInstance("SHA-256").let { bytes?.let(it::digest) ?: ProofChain.sha256(file) }.joinToString("") { "%02x".format(it) }
    override fun contentType() = type.toMediaType()
    override fun contentLength() = length
    override fun writeTo(sink: BufferedSink) = (if (bytes != null) Buffer().write(bytes) else file.source()).use { s ->
        val b = Buffer()
        while (true) { if (stop()) throw Yielded(); val n = s.read(b, 65_536); if (n < 0) break; sink.write(b, n); moved.addAndGet(n); mine.set((mine.get() ?: 0) + n) }
    }
    companion object { /** Octets partis depuis le lancement de l'app : dit si un envoi avance, même quand un seul gros fichier prend plusieurs minutes. */ val moved = java.util.concurrent.atomic.AtomicLong()
        private val mine = ThreadLocal<Long>()
        /** Envoi raté : ses octets ne comptent pas. Sinon un serveur qui reçoit tout puis refuse (disque plein) passerait pour un envoi qui avance, sans fin. */
        fun <T> counted(put: () -> T): T { mine.set(0); try { return put() } catch (e: Throwable) { moved.addAndGet(-(mine.get() ?: 0)); throw e } }
    }
}

/** Une destination d'envoi. L'app n'a besoin que d'écrire : jamais de suppression côté serveur (Q10C). */
interface Destination {
    val id: String
    val label: String
    /** Nom ou adresse du serveur (pour les messages d'aide). */
    val host: String? get() = null
    /** Vrai si le récepteur assemble lui-même les morceaux en une seule vidéo. */
    val assembles: Boolean get() = false
    /** Le téléphone vient de changer de réseau : oublier les connexions ouvertes sur l'ancien. */
    fun networkChanged() {}
    fun ensureDir(path: String) {}
    fun put(remotePath: String, file: File)
    /** Comme [put], mais abandonne (exception [Yielded]) dès que [stop] devient vrai. */
    fun put(remotePath: String, file: File, stop: () -> Boolean) = put(remotePath, file)
    fun test(): String

    companion object {
        /**
         * Même appareil qu'avant ? [old] et [new] : « empreinte du certificat|serveur ». L'empreinte fait foi quand elle est connue des deux
         * côtés : un NAS qui change d'adresse reste le même, un ordinateur remplacé à la même adresse ne l'est pas.
         */
        fun sameServer(old: String, new: String): Boolean {
            val (pinA, hostA) = old.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            val (pinB, hostB) = new.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            return if (pinA.isNotEmpty() && pinB.isNotEmpty()) pinA.equals(pinB, true) else hostA.equals(hostB, true)
        }

        fun configured(s: Settings): List<Destination> = buildList {
            if (s.webdavConfigured) add(WebDavClient(s.webdavUrl, s.webdavUser, s.webdavPassword, s.webdavPin))
            if (s.pcConfigured) add(WebDavClient(listOf(s.pcUrl) + s.pcAltUrls, s.pcUser, s.pcPassword, s.pcPin, id = "pc", label = "Ordinateur", assembles = s.pcAssembles))
            // Une adresse S3 mal saisie ne doit jamais faire planter l'app : la destination est simplement ignorée.
            if (s.s3Configured) runCatching { S3Client(s.s3Endpoint, s.s3Region, s.s3Bucket, s.s3AccessKey, s.s3SecretKey) }.getOrNull()?.let { add(it) }
        }
    }
}
