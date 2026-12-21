package org.temoin

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Envoi WebDAV (Q19A/C) : NAS Synology/QNAP/TrueNAS, Nextcloud, ownCloud…
 * Gratuit, sans API payante : seulement des requêtes HTTP(S) standard.
 * Droit d'écriture seul suffisant : l'app ne supprime jamais rien côté serveur (Q10C).
 */
class WebDavClient(private val baseUrl: String, user: String, pass: String) : Destination {
    override val id = "webdav"
    override val label = "NAS / WebDAV"
    private val auth = if (user.isNotEmpty()) Credentials.basic(user, pass) else null
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val made = HashSet<String>()

    private fun req(path: String) = Request.Builder().url("$baseUrl/$path").apply { auth?.let { header("Authorization", it) } }

    /** Crée les dossiers parents (MKCOL), en ignorant ceux qui existent déjà. */
    override fun ensureDir(path: String) {
        var acc = ""
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            acc = if (acc.isEmpty()) part else "$acc/$part"
            if (acc in made) continue
            http.newCall(req("$acc/").method("MKCOL", null).build()).execute().use { r ->
                // 201 créé ; 405 existe déjà ; 301 redirection vers le dossier existant
                if (r.code !in listOf(201, 405, 301) && !r.isSuccessful) throw IOException("MKCOL $acc : HTTP ${r.code}")
            }
            made += acc
        }
    }

    override fun put(remotePath: String, file: File) {
        val type = when {
            file.name.endsWith(".json") -> "application/json"
            file.name.endsWith(".mp4") -> "video/mp4"
            else -> "application/octet-stream"
        }
        http.newCall(req(remotePath).put(file.asRequestBody(type.toMediaType())).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("PUT ${file.name} : HTTP ${r.code}")
        }
    }

    /** Test de configuration : écrit un petit fichier dans le dossier de l'app. */
    override fun test(): String = runCatching {
        ensureDir(ROOT)
        http.newCall(req("$ROOT/test-connexion.txt").put("Témoin : connexion OK".toRequestBody("text/plain".toMediaType())).build())
            .execute().use { r -> if (!r.isSuccessful) throw IOException("HTTP ${r.code}") }
        "Connexion réussie : fichier test écrit dans $ROOT/"
    }.getOrElse { "Échec : ${it.message}" }

    companion object { const val ROOT = "Temoin" }
}
