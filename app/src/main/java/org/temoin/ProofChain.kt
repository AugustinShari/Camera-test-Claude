package org.temoin

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Valeur de preuve (Q24) : chaque segment reçoit son empreinte SHA-256, et une empreinte
 * « chaînée » qui dépend de tous les segments précédents. Retirer, modifier ou réordonner
 * un segment casse la chaîne. Le manifeste est renvoyé après chaque segment.
 * À venir : horodatage RFC 3161 (serveurs gratuits) et C2PA.
 */
class ProofChain(private val sessionDir: File, private val encrypted: Boolean, private val variant: String) {
    private val manifest = File(sessionDir, "manifest.json")
    private val segments = JSONArray()
    private var chain = ByteArray(32)

    val manifestFile get() = manifest

    @Synchronized
    fun add(segment: File): File {
        val h = sha256(segment)
        chain = MessageDigest.getInstance("SHA-256").run { update(chain); update(h); digest() }
        segments.put(JSONObject().apply {
            put("file", segment.name)
            put("bytes", segment.length())
            put("sha256", h.hex())
            put("chain", chain.hex())
            put("closedAtMs", System.currentTimeMillis())
        })
        val doc = JSONObject().apply {
            put("app", "Témoin 0.2.3")
            put("session", if (variant == "light") sessionDir.parentFile!!.name else sessionDir.name)
            put("variant", variant) // "full" (pleine qualité) ou "light" (version légère)
            put("encrypted", if (encrypted) "age v1 (X25519) — les empreintes portent sur la vidéo déchiffrée" else "non")
            put("algorithm", "chain_n = SHA-256(chain_{n-1} || SHA-256(segment_n)), chain_0 = 32 octets nuls")
            put("segments", segments)
        }
        val tmp = File(sessionDir, "manifest.json.part")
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
