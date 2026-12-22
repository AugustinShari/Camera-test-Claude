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

/** Fichier envoyé en flux (jamais en entier en mémoire), abandonné dès que [stop] devient vrai. */
class FileBody(private val file: File, private val type: String, private val stop: () -> Boolean) : RequestBody() {
    override fun contentType() = type.toMediaType()
    override fun contentLength() = file.length()
    override fun writeTo(sink: BufferedSink) = file.source().use { s ->
        val b = Buffer()
        while (true) { if (stop()) throw Yielded(); val n = s.read(b, 65_536); if (n < 0) break; sink.write(b, n) }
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
