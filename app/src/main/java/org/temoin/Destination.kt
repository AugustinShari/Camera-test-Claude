package org.temoin

import java.io.File
import java.io.IOException

/** Réponse HTTP d'erreur. « Définitive » : réessayer tout de suite ne servirait à rien (sauf 401, 408, 429). */
class HttpException(val code: Int, message: String) : IOException(message) {
    val permanent get() = code in 400..499 && code !in listOf(401, 408, 429)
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
    fun test(): String

    companion object {
        fun configured(s: Settings): List<Destination> = buildList {
            if (s.webdavConfigured) add(WebDavClient(s.webdavUrl, s.webdavUser, s.webdavPassword, s.webdavPin))
            if (s.pcConfigured) add(WebDavClient(listOf(s.pcUrl) + s.pcAltUrls, s.pcUser, s.pcPassword, s.pcPin, id = "pc", label = "Ordinateur", assembles = s.pcAssembles))
            // Une adresse S3 mal saisie ne doit jamais faire planter l'app : la destination est simplement ignorée.
            if (s.s3Configured) runCatching { S3Client(s.s3Endpoint, s.s3Region, s.s3Bucket, s.s3AccessKey, s.s3SecretKey) }.getOrNull()?.let { add(it) }
        }
    }
}
