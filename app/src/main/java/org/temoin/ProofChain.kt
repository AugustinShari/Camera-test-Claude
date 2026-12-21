package org.temoin

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Valeur de preuve (Q24) : chaque segment reçoit son empreinte SHA-256, et une empreinte
 * « chaînée » qui dépend de tous les segments précédents. Retirer, modifier ou réordonner
 * un segment casse la chaîne. À la fin, l'empreinte du fichier complet est ajoutée, puis
 * le manifeste entier est horodaté par une autorité tierce (RFC 3161).
 */
class ProofChain(
    private val manifestDir: File,
    private val session: String,
    private val encrypted: Boolean,
    private val variant: String,
    manifestName: String = "manifest.json",
) {
    private val manifest = File(manifestDir, manifestName)
    private val segments = JSONArray()
    private val complete = JSONArray()
    private var chain = ByteArray(32)

    val manifestFile get() = manifest

    @Synchronized
    fun add(segment: File, durationUs: Long): File {
        val h = sha256(segment)
        chain = MessageDigest.getInstance("SHA-256").run { update(chain); update(h); digest() }
        segments.put(JSONObject().apply {
            put("file", segment.relativeTo(manifestDir).invariantSeparatorsPath)
            put("bytes", segment.length())
            put("durationMs", durationUs / 1000)
            put("sha256", h.hex())
            put("chain", chain.hex())
            put("closedAtMs", System.currentTimeMillis())
        })
        return write()
    }

    @Synchronized
    fun totalDurationMs(): Long = (0 until segments.length()).sumOf { segments.getJSONObject(it).optLong("durationMs") }

    /** Fichier unique de la prise entière (empreinte de la vidéo en clair). */
    @Synchronized
    fun addComplete(name: String, sha256: ByteArray, bytes: Long, durationMs: Long): File {
        complete.put(JSONObject().apply {
            put("file", name); put("bytes", bytes); put("durationMs", durationMs); put("sha256", sha256.hex())
            put("note", "même vidéo que la suite des segments, réunie en un seul fichier (une partie par changement de caméra)")
        })
        return write()
    }

    private fun write(): File {
        val doc = JSONObject().apply {
            put("app", "Témoin ${BuildConfig.VERSION_NAME}")
            put("session", session)
            put("variant", variant) // "full" (pleine qualité) ou "light" (version légère)
            put("encrypted", if (encrypted) "age v1 (X25519) — les empreintes portent sur la vidéo déchiffrée" else "non")
            put("algorithm", "chain_n = SHA-256(chain_{n-1} || SHA-256(segment_n)), chain_0 = 32 octets nuls")
            put("segments", segments)
            if (complete.length() > 0) put("complete", complete)
        }
        val tmp = File(manifestDir, manifest.name + ".part")
        tmp.writeText(doc.toString(2))
        tmp.renameTo(manifest)
        return manifest
    }

    companion object {
        fun sha256(f: File): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
            return md.digest()
        }
        fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    }
}
