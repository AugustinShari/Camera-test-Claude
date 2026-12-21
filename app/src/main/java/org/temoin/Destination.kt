package org.temoin

import java.io.File

/** Une destination d'envoi. L'app n'a besoin que d'écrire : jamais de suppression côté serveur (Q10C). */
interface Destination {
    val id: String
    val label: String
    /** Nom ou adresse du serveur (pour les messages d'aide). */
    val host: String? get() = null
    fun ensureDir(path: String) {}
    fun put(remotePath: String, file: File)
    fun test(): String

    companion object {
        fun configured(s: Settings): List<Destination> = buildList {
            if (s.webdavConfigured) add(WebDavClient(s.webdavUrl, s.webdavUser, s.webdavPassword, s.webdavPin))
            if (s.pcConfigured) add(WebDavClient(s.pcUrl, s.pcUser, s.pcPassword, s.pcPin, id = "pc", label = "Ordinateur"))
            if (s.s3Configured) add(S3Client(s.s3Endpoint, s.s3Region, s.s3Bucket, s.s3AccessKey, s.s3SecretKey))
        }
    }
}
