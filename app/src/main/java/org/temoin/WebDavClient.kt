package org.temoin

import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Envoi WebDAV (Q19A/C) : NAS Synology/QNAP/TrueNAS, Nextcloud, ownCloud…
 * Gratuit, sans API payante : seulement des requêtes HTTP(S) standard.
 * Droit d'écriture seul suffisant : l'app ne supprime jamais rien côté serveur (Q10C).
 */
class WebDavClient(private val bases: List<String>, user: String, pass: String, pin: String = "",
                   override val id: String = "webdav", override val label: String = "NAS / WebDAV", assembles: Boolean = false) : Destination {
    /** Le logiciel d'ordinateur annonce qu'il assemble lui-même les morceaux : inutile de lui envoyer aussi le fichier complet. */
    @Volatile override var assembles: Boolean = assembles; private set
    constructor(baseUrl: String, user: String, pass: String, pin: String = "") : this(listOf(baseUrl), user, pass, pin)

    /** Adresse qui a répondu en dernier, partagée entre les instances. */
    private val current get() = (lastGood[bases] ?: 0).coerceIn(bases.indices)
    private val baseUrl get() = bases[current]

    /**
     * Exécute [block] sur l'adresse qui marchait. Si elle ne répond plus (ou au tout premier envoi), toutes les adresses de
     * l'ordinateur sont essayées presque en même temps et la première qui répond est gardée : Wi-Fi de la maison, 4G par
     * Tailscale… sans jamais attendre l'une après l'autre des adresses injoignables. Aucune n'a répondu à temps (antenne saturée) : l'envoi est
     * tenté directement, avec toute la patience habituelle, vers une adresse à chaque essai en commençant par la dernière qui marchait.
     */
    private fun <T> onBase(block: (String) -> T): T {
        var failure: IOException? = null; var slow = false
        if (bases.size == 1 || lastGood[bases] != null && bases !in moved) {
            try { return done(block(baseUrl)) }
            catch (e: IOException) { if (bases.size == 1 || e is HttpException || e is Yielded) throw e; failure = e } // HttpException : le serveur a répondu, inutile d'essayer ailleurs
        }
        val found = race { if (failure == null || it is javax.net.ssl.SSLException) failure = it; if (it is java.io.InterruptedIOException) slow = true }
        if (found == null && !slow) throw failure ?: IOException("aucune adresse ne répond")
        val i = found ?: ((lastGood[bases] ?: 0) + turn.merge(bases, 1, Int::plus)!! - 1) % bases.size
        val r = try { block(bases[i]) } catch (e: IOException) { throw if (found == null && e !is HttpException && failure is javax.net.ssl.SSLException) failure!! else e }
        lastGood[bases] = i; moved -= bases; turn.remove(bases)
        return done(r)
    }

    private fun <T> done(r: T): T { (r as? okhttp3.Response)?.header("X-Temoin-Assemble")?.let { assembles = it == "1" }; return r }

    /** Première adresse qui répond avec le bon certificat (le mot de passe ne part jamais vers un autre serveur). */
    private fun race(onError: (IOException) -> Unit): Int? {
        val winner = CompletableFuture<Int>(); val left = AtomicInteger(bases.size); val errors = ConcurrentLinkedQueue<IOException>()
        val calls = bases.map { base -> asker.newCall(req(base, "").head().build()) }
        calls.forEachIndexed { i, c ->
            // Tailscale d'abord : cette adresse reste valable en changeant de réseau. Les autres partent juste après.
            timer.schedule({
                if (!winner.isDone) c.enqueue(object : Callback {
                    override fun onResponse(call: Call, response: Response) { response.close(); winner.complete(i) }
                    override fun onFailure(call: Call, e: IOException) { errors += e; if (left.decrementAndGet() == 0) winner.complete(-1) }
                })
            }, i * 250L, TimeUnit.MILLISECONDS)
        }
        val found = try { winner.get(8, TimeUnit.SECONDS).takeIf { it >= 0 } } catch (e: TimeoutException) { null } finally { calls.forEach { it.cancel() } }
        if (found == null) errors.forEach(onError)
        return found
    }

    private val auth = if (user.isNotEmpty()) Credentials.basic(user, pass, Charsets.UTF_8) else null
    private val http = Tls.client(pin, renewable = id == "webdav", connectTimeoutS = if (bases.size > 1) 4 else 6)
    /** Gros fichiers : plus de patience, car un envoi abandonné repart de zéro. */
    private val big = Tls.client(pin, renewable = id == "webdav", connectTimeoutS = if (bases.size > 1) 4 else 6, deadMs = 25_000)
    private val asker = http.newBuilder().readTimeout(4, TimeUnit.SECONDS).callTimeout(7, TimeUnit.SECONDS).build()
    // Autre réseau : l'adresse qui marchait peut y être celle d'un inconnu, qui laisserait attendre. Toutes sont essayées à nouveau.
    override fun networkChanged() { moved += bases; http.connectionPool.evictAll(); big.connectionPool.evictAll() } // connexions liées à l'ancien réseau
    /** Adresse à revérifier : c'est la première, celle de Tailscale, qui compte pour conseiller de l'ouvrir. */
    override val host: String? get() = Tls.hostOf(if (bases in moved) bases[0] else baseUrl)
    private val made: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet() // deux voies d'envoi en parallèle

    private fun req(base: String, path: String) = Request.Builder().url("$base/$path").apply { auth?.let { header("Authorization", it) } }

    /** Crée les dossiers parents (MKCOL), en ignorant ceux qui existent déjà. */
    override fun ensureDir(path: String) {
        try { makeDirs(path) } catch (e: HttpException) {
            if (e.code != 404 && e.code != 409) throw e
            made.clear(); makeDirs(path) // un dossier parent a disparu (vidé, ou autre dossier choisi sur l'ordinateur) : tout recréer
        }
    }

    private fun makeDirs(path: String) {
        var acc = ""
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            acc = if (acc.isEmpty()) part else "$acc/$part"
            if ("$baseUrl/$acc" in made) continue
            onBase { base -> http.newCall(req(base, "$acc/").method("MKCOL", null).build()).execute() }.use { r ->
                // 201 créé ; 405 existe déjà ; 301 vers le même dossier, à la barre oblique finale près : il existe
                val same = r.code == 301 && r.header("Location")?.let { r.request.url.resolve(it) }?.let { it.host == r.request.url.host && it.encodedPath.trimEnd('/') == r.request.url.encodedPath.trimEnd('/') } == true
                if (r.code != 405 && !same && !r.isSuccessful) throw HttpException(r.code, "MKCOL $acc : HTTP ${r.code}")
            }
            made += "$baseUrl/$acc"
        }
    }

    /** L'ordinateur a annoncé un disque plein : lui redemander des nouvelles au lieu d'envoyer la vidéo pour rien (données mobiles). */
    @Volatile private var full = false
    private fun checkRoom() {
        full = onBase { base -> http.newCall(req(base, "").head().build()).execute() }.use { it.header("X-Temoin-Disque") == "plein" }
        if (full) throw HttpException(507, "disque plein")
    }

    override fun put(remotePath: String, file: File) = put(remotePath, file) { false }
    override fun put(remotePath: String, file: File, stop: () -> Boolean) {
        if (full) checkRoom()
        val type = when {
            file.name.endsWith(".json") -> "application/json"
            file.name.endsWith(".mp4") -> "video/mp4"
            else -> "application/octet-stream"
        }
        val client = if (file.length() > BIG) big else http
        fun send() = onBase { base -> client.newCall(req(base, remotePath).put(FileBody(file, type, stop)).build()).execute() }.use { r ->
            if (r.code == 507) { full = assembles; throw HttpException(507, "disque plein") }
            if (!r.isSuccessful) throw HttpException(r.code, "PUT ${file.name} : HTTP ${r.code}")
            r.code
        }.let { code ->
            // Un serveur WebDAV répond 201 ou 204. Autre chose peut venir d'une page web (portail, maintenance) qui n'a rien gardé : vérifier.
            if (code != 201 && code != 204 && onBase { base -> http.newCall(req(base, remotePath).head().build()).execute() }.use { !it.isSuccessful || it.header("Content-Length")?.toLongOrNull() != file.length() })
                throw NotKeptException("PUT ${file.name} : HTTP $code, mais le fichier n'y est pas")
        }
        try { send() } catch (e: HttpException) {
            // Le dossier n'existe plus là-bas (dossier de réception changé ou vidé) : le recréer, sinon toute la suite serait refusée.
            if (e.code !in setOf(401, 408, 429, 507)) made.clear() // certains serveurs répondent 403 ou 500 : dossiers revérifiés au prochain essai
            if (e.code != 404 && e.code != 409) throw e
            makeDirs(remotePath.substringBeforeLast('/', "")); send()
        }
    }

    /** PROPFIND (lecture des dossiers) : renvoie le code HTTP et les noms trouvés. */
    private fun propfind(url: String, depth: Int): Pair<Int, List<String>> {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        val r = http.newCall(Request.Builder().url(url).apply { auth?.let { header("Authorization", it) } }
            .header("Depth", depth.toString())
            .method("PROPFIND", body.toRequestBody("application/xml".toMediaType())).build()).execute()
        return r.use { resp ->
            val xml = resp.peekBody(4L shl 20).string() // une réponse sans fin remplirait la mémoire
            val hrefs = Regex("<(?:[A-Za-z0-9]+:)?href>([^<]+)</(?:[A-Za-z0-9]+:)?href>").findAll(xml)
                .map { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8").trimEnd('/').substringAfterLast('/') }
                .filter { it.isNotEmpty() }.distinct().toList()
            resp.code to hrefs
        }
    }

    /** Test de configuration, avec un diagnostic compréhensible en cas d'échec. */
    override fun test(): String {
        // Plusieurs adresses (ordinateur) : une seule qui répond suffit.
        var last = "Échec : aucune adresse configurée"
        for (i in bases.indices) {
            lastGood[bases] = i; moved -= bases
            last = testCurrent()
            if (!last.startsWith("Échec")) return last
        }
        return last
    }

    /** Dossiers visibles à la racine de cette adresse (assistant NAS). */
    fun listFolders(): List<String> {
        val (code, names) = propfind("$baseUrl/", 1)
        when (code) {
            207 -> return names
            401 -> throw HttpException(401, "Identifiant ou mot de passe refusé par le NAS")
            403 -> throw HttpException(403, "Ce compte n'a pas le droit d'utiliser WebDAV sur le NAS")
            else -> throw HttpException(code, "Le NAS répond, mais pas comme un serveur WebDAV (HTTP $code)")
        }
    }

    private fun testCurrent(): String = runCatching {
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
            in 300..399 -> return "Échec : ce serveur renvoie vers une autre adresse (HTTP $code). Ouvrez cette adresse dans un navigateur, puis recopiez ici celle qui s'affiche."
            else -> return "Échec : le serveur répond (HTTP $code) mais pas comme un serveur WebDAV. Vérifiez que WebDAV est activé et le numéro de port."
        }
        ensureDir(ROOT)
        http.newCall(req(baseUrl, "$ROOT/test-connexion.txt").put("Témoin : connexion OK".toRequestBody("text/plain".toMediaType())).build())
            .execute().use { r -> if (!r.isSuccessful) throw IOException("écriture refusée (HTTP ${r.code})") }
        "Connexion réussie : fichier test écrit dans $ROOT/"
    }.getOrElse { "Échec : ${it.message}" }

    companion object {
        const val ROOT = "Temoin"
        private const val BIG = 2_000_000L
        private val lastGood = java.util.concurrent.ConcurrentHashMap<List<String>, Int>()
        /** Ordinateurs dont l'adresse est à revérifier depuis un changement de réseau. */
        private val moved: MutableSet<List<String>> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        private val turn = java.util.concurrent.ConcurrentHashMap<List<String>, Int>()
        private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "adresses").apply { isDaemon = true } }
    }
}
