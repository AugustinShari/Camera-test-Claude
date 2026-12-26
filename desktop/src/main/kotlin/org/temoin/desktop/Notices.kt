package org.temoin.desktop

import org.json.JSONArray
import org.json.JSONObject
import org.temoin.Notice
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Prévient les téléphones qu'une vidéo n'est plus sur cet ordinateur (docs/ECHANGE.md, partie 9). Tout est dans les réglages du logiciel : sa clé,
 * les adresses d'avis, et ce qui attend encore de partir.  Jamais une erreur
 * au-dehors : recevoir les vidéos passe avant prévenir. [present] : prises qui sont ici, null si le dossier est introuvable ; renvoyée entre-temps, une vidéo n'est plus annoncée absente. [send] : envoi réel, remplacé dans les essais.
 */
class Notices(configDir: File, private val log: (String) -> Unit, private val present: () -> Collection<String>? = { emptyList() }, private val send: (ByteArray, WebPush.Phone, KeyPair) -> Int = WebPush::send) {
    private class Waiting(val mark: String, val url: String, val since: Long)

    private val file = File(configDir, "avis.json")
    private lateinit var keys: KeyPair
    private val phones = LinkedHashMap<String, WebPush.Phone>()
    private val waiting = ArrayList<Waiting>()
    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "avis").apply { isDaemon = true } }

    /** Faux : le fichier existe mais n'a pas pu être lu ; il n'est alors jamais remplacé, il contient peut-être de vraies adresses. */
    private var mine = true
    private var unsaved = false

    init {
        configDir.mkdirs()
        val content = read()
        if (content == null || runCatching { load(content) }.isFailure) {
            if (content != null) log("Avis au téléphone : réglages abîmés, refaits.")
            phones.clear(); waiting.clear(); keys = WebPush.newKeys(); if (mine) save()
        }
        worker.scheduleWithFixedDelay({ runCatching { flush() } }, 20, 60, TimeUnit.SECONDS)
    }

    /** Clé publique donnée au téléphone : lui seul et cet ordinateur peuvent alors se servir de l'adresse. */
    val key: String @Synchronized get() = WebPush.text(WebPush.raw(keys.public))

    /** Un antivirus ou une sauvegarde peut tenir le fichier un instant. Null : rien à lire. */
    private fun read(): String? {
        repeat(5) { if (!file.isFile) return null; try { return file.readText() } catch (e: IOException) { log("Avis au téléphone : réglages occupés (${e.javaClass.simpleName})."); Thread.sleep(200) } }
        mine = false; return null
    }

    private fun load(content: String) {
        val j = JSONObject(content)
        keys = KeyPair(WebPush.publicKey(WebPush.bytes(j.getString("publique"))), KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(WebPush.bytes(j.getString("privee")))))
        j.getJSONArray("telephones").let { a -> for (i in 0 until a.length()) phone(a.getJSONObject(i))?.let { phones[it.url] = it } }
        j.getJSONArray("attente").let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { waiting += Waiting(it.getString("marque"), it.getString("url"), it.getLong("depuis")) } }
    }

    /** Disque plein, fichier tenu par un autre logiciel : tout reste en mémoire, et le passage suivant réessaie. */
    private fun save() {
        if (!mine) return
        unsaved = try { write(); false } catch (e: IOException) { if (!unsaved) log("Avis au téléphone : réglages non enregistrés pour l'instant (${e.javaClass.simpleName})."); true }
    }

    private fun write() {
        val j = JSONObject().put("publique", WebPush.text(WebPush.raw(keys.public))).put("privee", WebPush.text(keys.private.encoded))
            .put("telephones", JSONArray(phones.values.map { JSONObject().put("url", it.url).put("p256dh", WebPush.text(it.key)).put("auth", WebPush.text(it.auth)) }))
            .put("attente", JSONArray(waiting.map { JSONObject().put("marque", it.mark).put("url", it.url).put("depuis", it.since) }))
        val tmp = File(file.path + ".nouveau"); FileOutputStream(tmp).use { it.write(j.toString().toByteArray()); it.fd.sync() }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Adresse d'avis, si elle est acceptable : service de Google et rien d'autre, clé valable. */
    private fun phone(j: JSONObject): WebPush.Phone? = runCatching {
        val url = j.getString("url"); val key = WebPush.bytes(j.getString("p256dh")); val auth = WebPush.bytes(j.getString("auth"))
        WebPush.publicKey(key)
        if (!URL.matches(url) || auth.size != 16) null else WebPush.Phone(url, key, auth)
    }.getOrNull()

    /** « Téléphone perdu ou volé » : plus aucun n'est prévenu. Les siens redonnent leur adresse en lisant le nouveau code. */
    @Synchronized fun forgetAll() { phones.clear(); waiting.clear(); save() }

    /** Un téléphone relié donne l'adresse où le prévenir. Faux si elle n'est pas acceptable. */
    @Synchronized fun register(content: ByteArray): Boolean {
        val p = runCatching { phone(JSONObject(content.decodeToString())) }.getOrNull() ?: return false
        val old = phones.remove(p.url); phones[p.url] = p
        while (phones.size > MOST_PHONES) phones.remove(phones.keys.first())
        if (old == null || !old.key.contentEquals(p.key) || !old.auth.contentEquals(p.auth)) { save(); log("Ce téléphone sera prévenu si une vidéo quitte cet ordinateur.") }
        return true
    }

    /** Ces enregistrements ne sont plus ici. Un court instant est laissé pour réunir ceux d'une même suppression en un seul avis. */
    @Synchronized fun gone(names: List<String>, waitMs: Long = 1_500) {
        if (phones.isEmpty() || names.isEmpty()) return
        val now = System.currentTimeMillis()
        for (u in phones.keys) for (n in names) waiting += Waiting(Notice.mark(n), u, now)
        save(); worker.schedule({ runCatching { flush() } }, waitMs, TimeUnit.MILLISECONDS)
    }

    /** Envoie ce qui attend. Sans réseau, tout reste pour le passage suivant. */
    internal fun flush() {
        val batches = synchronized(this) {
            if (unsaved) save()
            if (waiting.isEmpty()) return
            val limit = System.currentTimeMillis() - KEEP_MS
            val back = (present() ?: return).mapTo(HashSet(), Notice::mark) // dossier introuvable, disque débranché : ne rien annoncer
            if (waiting.removeIf { it.since < limit || it.url !in phones || it.mark in back }) save()
            waiting.groupBy { it.url }.flatMap { (u, l) -> l.chunked(Notice.MOST).map { phones.getValue(u) to it } }
        }
        for ((phone, l) in batches) {
            val code = runCatching { send(Notice.encode(l.map { it.mark }.distinct()), phone, synchronized(this) { keys }) }.getOrDefault(0)
            synchronized(this) {
                if (code in 200..299) { waiting.removeAll(l.toSet()); log("Téléphone prévenu : ${if (l.size == 1) "une vidéo n'est" else "${l.size} vidéos ne sont"} plus ici.") }
                else if (code == 404 || code == 410) { phones.remove(phone.url); waiting.removeIf { it.url == phone.url }; log("Un téléphone n'écoute plus ses avis : il en redonnera l'adresse à sa prochaine ouverture.") }
                else if (code in 400..499 && code != 429) { waiting.removeAll(l.toSet()); log("Avis au téléphone refusé par Google (réponse $code). Il l'apprendra à sa prochaine ouverture.") }
                else return@synchronized // pas de réseau : rien n'a changé
                save()
            }
        }
    }

    fun close() { worker.shutdownNow() }

    companion object {
        /** Seul service où cet ordinateur accepte d'écrire. */
        private val URL = Regex("https://fcm\\.googleapis\\.com/(fcm/send|wp)/[A-Za-z0-9_:=.-]{20,600}")
        private const val MOST_PHONES = 10
        private const val KEEP_MS = 7L * 24 * 3600 * 1000
    }
}
