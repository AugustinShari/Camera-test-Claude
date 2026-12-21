package org.temoin.desktop

import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.tsp.TimeStampResponse
import org.json.JSONObject
import org.temoin.Age
import java.io.File
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Vérification d'une prise : recalcule l'empreinte de chaque fichier (après déchiffrement s'il le faut),
 * la chaîne d'empreintes, et contrôle l'horodatage certifié RFC 3161. Peut aussi déchiffrer et
 * produire un rapport HTML lisible par un tiers (avocat, journaliste, enquêteur).
 */
class Verifier(private val identity: Age.Identity?) {
    data class Line(val ok: Boolean?, val what: String, val detail: String)
    data class Report(val session: File, val lines: List<Line>) {
        val ok get() = lines.none { it.ok == false } && lines.any { it.ok == true }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Empreinte SHA-256 de la vidéo en clair ; si [decryptTo] est fourni, y écrit aussi la vidéo déchiffrée. */
    private fun plainSha(f: File, decryptTo: File?): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        if (f.name.endsWith(".age")) {
            val id = identity ?: error("clé de secours nécessaire pour ce fichier chiffré")
            val sink: OutputStream = decryptTo?.also { it.parentFile.mkdirs() }?.outputStream()?.buffered() ?: OutputStream.nullOutputStream()
            sink.use { s -> DigestOutputStream(s, md).use { d -> f.inputStream().buffered().use { Age.decrypt(it, d, id) } } }
        } else {
            f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
            decryptTo?.let { f.copyTo(it, overwrite = true) }
        }
        return md.digest()
    }

    private fun find(dir: File, rel: String): File? = listOf(File(dir, rel), File(dir, "$rel.age")).firstOrNull { it.isFile }

    fun verify(session: File, decryptDir: File? = null, onProgress: (String) -> Unit = {}): Report {
        val lines = ArrayList<Line>()
        val manifests = (session.listFiles().orEmpty().toList() + File(session, "version-legere").listFiles().orEmpty().toList())
            .filter { it.isFile && it.name.startsWith("manifest") && it.name.endsWith(".json") }.sortedBy { it.path }
        if (manifests.isEmpty()) lines += Line(false, "Manifeste", "aucun manifest.json dans ce dossier : choisissez le dossier d'une prise")
        for (m in manifests) {
            val dir = m.parentFile
            val j = runCatching { JSONObject(m.readText()) }.getOrElse { lines += Line(false, m.name, "illisible : ${it.message}"); continue }
            val label = "${m.relativeTo(session).path} (${j.optString("variant")})"
            val segs = j.optJSONArray("segments")
            var chain = ByteArray(32)
            var missing = 0; var bad = 0; var good = 0
            for (i in 0 until (segs?.length() ?: 0)) {
                val s = segs!!.getJSONObject(i)
                val rel = s.getString("file")
                onProgress("Vérification de $rel")
                val f = find(dir, rel)
                val expected = s.getString("sha256")
                // La chaîne se recalcule à partir des empreintes du manifeste, que le fichier soit présent ou non.
                chain = MessageDigest.getInstance("SHA-256").run { update(chain); update(unhex(expected)); digest() }
                if (hex(chain) != s.getString("chain")) { lines += Line(false, label, "chaîne d'empreintes rompue au segment ${i + 1} : manifeste modifié"); bad++; break }
                if (f == null) { missing++; continue } // morceaux absents : normal si le fichier complet a remplacé la suite
                val out = decryptDir?.let { File(it, f.relativeTo(session).path.removeSuffix(".age")) }
                val got = runCatching { hex(plainSha(f, out)) }.getOrElse { lines += Line(false, rel, it.message ?: "erreur"); bad++; continue }
                if (got == expected) good++ else { bad++; lines += Line(false, rel, "empreinte différente : fichier modifié ou corrompu") }
            }
            lines += Line(if (bad == 0) true else false, label, "$good segment(s) vérifié(s)" + (if (missing > 0) ", $missing absent(s)" else "") + (if (bad > 0) ", $bad en échec" else ""))
            val complete = j.optJSONArray("complete")
            for (i in 0 until (complete?.length() ?: 0)) {
                val c = complete!!.getJSONObject(i)
                val f = find(dir, c.getString("file"))
                if (f == null) { lines += Line(null, c.getString("file"), "fichier complet absent de ce dossier"); continue }
                onProgress("Vérification de ${f.name}")
                val out = decryptDir?.let { File(it, f.relativeTo(session).path.removeSuffix(".age")) }
                val got = runCatching { hex(plainSha(f, out)) }.getOrElse { lines += Line(false, f.name, it.message ?: "erreur"); continue }
                lines += Line(got == c.getString("sha256"), c.getString("file"),
                    if (got == c.getString("sha256")) "vidéo complète intacte (${c.optLong("durationMs") / 1000} s)" else "empreinte différente : fichier modifié ou corrompu")
            }
            lines += checkTimestamp(m)
        }
        return Report(session, lines)
    }

    /** Horodatage RFC 3161 : l'empreinte datée doit être celle du manifeste, et la signature de l'autorité valide. */
    fun checkTimestamp(manifest: File): Line {
        val tsr = File(manifest.parentFile, manifest.nameWithoutExtension + ".tsr")
        if (!tsr.exists()) return Line(null, tsr.name, "pas d'horodatage certifié (pas de réseau en fin de prise ?)")
        return runCatching {
            val token = TimeStampResponse(tsr.readBytes()).timeStampToken ?: error("réponse sans jeton")
            val digest = MessageDigest.getInstance("SHA-256").digest(manifest.readBytes())
            if (!token.timeStampInfo.messageImprintDigest.contentEquals(digest)) return Line(false, tsr.name, "l'horodatage ne correspond pas à ce manifeste")
            val certs = token.certificates.getMatches(null).filterIsInstance<X509CertificateHolder>()
            val cert = certs.firstOrNull { token.sid.match(it) } ?: return Line(null, tsr.name, "daté du ${fmt(token.timeStampInfo.genTime)} ; certificat de l'autorité non inclus, signature à vérifier avec openssl")
            token.validate(JcaSimpleSignerInfoVerifierBuilder().build(cert))
            Line(true, tsr.name, "daté du ${fmt(token.timeStampInfo.genTime)} par « ${cert.subject} » (signature valide ; la confiance dans l'autorité elle-même se vérifie avec son certificat racine)")
        }.getOrElse { Line(false, tsr.name, "horodatage invalide : ${it.message}") }
    }

    private fun fmt(d: Date) = SimpleDateFormat("dd/MM/yyyy à HH:mm:ss (z)", Locale.FRANCE).format(d)
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    companion object {
        fun html(r: Report): String {
            fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            val rows = r.lines.joinToString("") { l ->
                val mark = when (l.ok) { true -> "✔"; false -> "✘"; null -> "–" }
                "<tr><td>$mark</td><td>${esc(l.what)}</td><td>${esc(l.detail)}</td></tr>"
            }
            return """<!DOCTYPE html><html lang="fr"><head><meta charset="utf-8"><title>Rapport de vérification Témoin</title>
<style>body{font:16px system-ui,sans-serif;max-width:900px;margin:2em auto;padding:0 1em}td{padding:6px;border-bottom:1px solid #ddd;vertical-align:top}</style></head><body>
<h1>Rapport de vérification</h1><p>Prise : <b>${esc(r.session.name)}</b><br>Vérifié le ${SimpleDateFormat("dd/MM/yyyy à HH:mm", Locale.FRANCE).format(Date())} avec le logiciel libre Témoin.</p>
<h2>${if (r.ok) "Résultat : aucune modification détectée" else "Résultat : anomalies détectées"}</h2>
<table>$rows</table>
<p>Méthode : chaque morceau et le fichier complet portent une empreinte SHA-256, enchaînées dans manifest.json (chain_n = SHA-256(chain_{n-1} || empreinte_n)) ;
le manifeste est daté par une autorité d'horodatage RFC 3161. Vérification indépendante possible avec <code>sha256sum</code> et <code>openssl ts -verify</code>.</p></body></html>"""
        }
    }
}
