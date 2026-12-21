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
class WebDavClient(private val baseUrl: String, user: String, pass: String, pin: String = "",
                   override val id: String = "webdav", override val label: String = "NAS / WebDAV") : Destination {
    private val auth = if (user.isNotEmpty()) Credentials.basic(user, pass, Charsets.UTF_8) else null
    private val http = Tls.client(pin)
    override val host: String? get() = Tls.hostOf(baseUrl)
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
                if (r.code !in listOf(201, 405, 301) && !r.isSuccessful) throw HttpException(r.code, "MKCOL $acc : HTTP ${r.code}")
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
            if (!r.isSuccessful) throw HttpException(r.code, "PUT ${file.name} : HTTP ${r.code}")
        }
    }

    /** PROPFIND (lecture des dossiers) : renvoie le code HTTP et les noms trouvés. */
    private fun propfind(url: String, depth: Int): Pair<Int, List<String>> {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        val r = http.newCall(Request.Builder().url(url).apply { auth?.let { header("Authorization", it) } }
            .header("Depth", depth.toString())
            .method("PROPFIND", body.toRequestBody("application/xml".toMediaType())).build()).execute()
        return r.use { resp ->
            val xml = resp.body?.string().orEmpty()
            val hrefs = Regex("<(?:[A-Za-z0-9]+:)?href>([^<]+)</(?:[A-Za-z0-9]+:)?href>").findAll(xml)
                .map { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8").trimEnd('/').substringAfterLast('/') }
                .filter { it.isNotEmpty() }.distinct().toList()
            resp.code to hrefs
        }
    }

    /** Test de configuration, avec un diagnostic compréhensible en cas d'échec. */
    override fun test(): String = runCatching {
        val (code, _) = propfind("$baseUrl/", 0)
        when (code) {
            207 -> {}
            401 -> return "Échec : identifiant ou mot de passe refusé (HTTP 401)."
            403 -> return "Échec : ce compte n'a pas le droit d'accéder à ce dossier en WebDAV (HTTP 403)."
            404 -> {
                val root = baseUrl.substringBefore("://") + "://" + baseUrl.substringAfter("://").substringBefore('/')
                val (rc, names) = runCatching { propfind("$root/", 1) }.getOrDefault(0 to emptyList())
                return if (rc == 207 && names.isNotEmpty())
                    "Échec : dossier introuvable (HTTP 404). Dossiers proposés par le NAS : ${names.joinToString(", ")}. " +
                        "Mettez l'un d'eux après l'adresse, en respectant les majuscules (ex. $root/${names.first()})."
                else if (rc == 207) "Échec : dossier introuvable (HTTP 404), et aucun dossier n'est visible pour ce compte."
                else "Échec : rien à cette adresse (HTTP 404), et la racine ne répond pas comme un serveur WebDAV (HTTP $rc) : vérifiez que WebDAV est activé et le numéro de port."
            }
            else -> return "Échec : le serveur répond (HTTP $code) mais pas comme un serveur WebDAV. Vérifiez que WebDAV est activé et le numéro de port."
        }
        ensureDir(ROOT)
        http.newCall(req("$ROOT/test-connexion.txt").put("Témoin : connexion OK".toRequestBody("text/plain".toMediaType())).build())
            .execute().use { r -> if (!r.isSuccessful) throw IOException("écriture refusée (HTTP ${r.code})") }
        "Connexion réussie : fichier test écrit dans $ROOT/"
    }.getOrElse { "Échec : ${it.message}" }

    companion object { const val ROOT = "Temoin" }
}
