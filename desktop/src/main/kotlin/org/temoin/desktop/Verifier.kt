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
class Verifier(private val identities: List<Age.Identity>) {
    constructor(identity: Age.Identity?) : this(listOfNotNull(identity))
    /** [media] : ligne qui atteste l'intégrité d'une VIDÉO (seules ces lignes peuvent rendre le verdict « intact »). */
    data class Line(val ok: Boolean?, val what: String, val detail: String, val media: Boolean = false)
    data class Report(val session: File, val lines: List<Line>) {
        val ok get() = lines.none { it.ok == false } && lines.any { it.media && it.ok == true }
        /** Des vidéos chiffrées n'ont pas pu être contrôlées, faute de la bonne clé de secours. */
        var sealed = false
    }

    /** Aucune des clés de secours saisies n'ouvre ce fichier : il n'a pas pu être contrôlé, ce qui n'est pas une anomalie. */
    private class NoKey : Exception()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Empreinte SHA-256 de la vidéo en clair ; si [decryptTo] est fourni, y écrit aussi la vidéo déchiffrée. */
    private fun plainSha(f: File, decryptTo: File?): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        if (f.name.endsWith(".age")) {
            // Plusieurs téléphones, donc plusieurs clés de secours : chacune est essayée.
            val opened = identities.any { id ->
                md.reset()
                val sink: OutputStream = decryptTo?.also { it.parentFile.mkdirs() }?.outputStream()?.buffered() ?: OutputStream.nullOutputStream()
                try { sink.use { s -> DigestOutputStream(s, md).use { d -> f.inputStream().buffered().use { Age.decrypt(it, d, id) } } }; true } catch (e: Age.WrongKeyException) { false }
            }
            if (!opened) { decryptTo?.delete(); throw NoKey() }
        } else {
            f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
            decryptTo?.let { f.copyTo(it, overwrite = true) }
        }
        return md.digest()
    }

    /**
     * Fichier désigné par le manifeste, jamais en dehors du dossier de la prise (manifeste falsifié). Présent à la fois chiffré et en clair,
     * c'est le premier arrivé qui est contrôlé, celui de la vidéo assemblée ; sans journal, le chiffré, qu'on ne peut pas ajouter après coup sans le dire.
     */
    private fun find(base: File, dir: File, rel: String, journal: Journal): File? = listOf(File(dir, "$rel.age"), File(dir, rel))
        .map { it.canonicalFile }.filter { it.isFile && it.path.startsWith(base.path + File.separator) }
        .also { if (it.size > 1) twice++ }.minByOrNull { journal.rank(it.relativeTo(base).invariantSeparatorsPath) }
    private var twice = 0

    private fun outFor(base: File, decryptDir: File?, f: File): File? {
        decryptDir ?: return null
        val root = decryptDir.canonicalFile
        val out = File(root, f.relativeTo(base).path.removeSuffix(".age")).canonicalFile
        return out.takeIf { it.path.startsWith(root.path + File.separator) && it != f }
    }

    fun verify(session: File, decryptDir: File? = null, onProgress: (String) -> Unit = {}): Report {
        val lines = ArrayList<Line>(); var closed = false; twice = 0
        val base = session.canonicalFile; val journal = Journal(session)
        val manifests = (session.listFiles().orEmpty().toList() + File(session, "version-legere").listFiles().orEmpty().toList())
            .filter { it.isFile && it.name.startsWith("manifest") && it.name.endsWith(".json") }.sortedBy { it.path }
        if (manifests.isEmpty()) lines += Line(false, "Manifeste", "aucun manifest.json dans ce dossier : choisissez le dossier d'une prise")
        for (m in manifests) {
            val dir = m.parentFile
            val j = Manifests.read(m) ?: run { lines += Line(false, m.name, "illisible"); null } ?: continue
            val label = "${m.relativeTo(session).path} (${j.optString("variant")})"
            val segs = j.optJSONArray("segments")
            var chain = ByteArray(32)
            var missing = 0; var bad = 0; var good = 0; var sealed = 0
            for (i in 0 until (segs?.length() ?: 0)) {
                val s = segs!!.getJSONObject(i)
                val rel = s.getString("file")
                onProgress("Vérification de $rel")
                val f = find(base, dir, rel, journal)
                val expected = s.getString("sha256")
                // La chaîne se recalcule à partir des empreintes du manifeste, que le fichier soit présent ou non.
                chain = MessageDigest.getInstance("SHA-256").run { update(chain); update(unhex(expected)); digest() }
                if (hex(chain) != s.getString("chain")) { lines += Line(false, label, "chaîne d'empreintes rompue au segment ${i + 1} : manifeste modifié"); bad++; break }
                if (f == null) { missing++; continue } // morceaux absents : normal si le fichier complet a remplacé la suite
                val out = outFor(base, decryptDir, f)
                val got = runCatching { hex(plainSha(f, out)) }.getOrElse { if (it is NoKey) { sealed++; closed = true; continue }; lines += Line(false, rel, it.message ?: "erreur"); bad++; continue }
                if (got == expected) good++ else { bad++; lines += Line(false, rel, "empreinte différente : fichier modifié ou corrompu") }
            }
            val total = segs?.length() ?: 0
            val segsOk = bad == 0 && total > 0 && good == total
            lines += Line(if (bad > 0) false else if (good > 0) true else null, label,
                "$good segment(s) vérifié(s) sur $total" + (if (missing > 0) ", $missing absent(s) de ce dossier" else "") + (if (sealed > 0) ", $sealed non contrôlé(s) faute de la bonne clé de secours" else "") + (if (bad > 0) ", $bad en échec" else ""),
                media = segsOk)
            val complete = j.optJSONArray("complete")
            for (i in 0 until (complete?.length() ?: 0)) {
                val c = complete!!.getJSONObject(i)
                val f = find(base, dir, c.getString("file"), journal)
                if (f == null) { lines += Line(null, c.getString("file"), "fichier complet absent de ce dossier"); continue }
                onProgress("Vérification de ${f.name}")
                val got = runCatching { hex(plainSha(f, outFor(base, decryptDir, f))) }.getOrElse { if (it is NoKey) { closed = true; lines += Line(null, f.name, "chiffré : non contrôlé, faute de la bonne clé de secours"); continue }; lines += Line(false, f.name, it.message ?: "erreur"); continue }
                val good1 = got == c.getString("sha256")
                lines += Line(good1, c.getString("file"),
                    if (good1) "vidéo complète intacte (${c.optLong("durationMs") / 1000} s)" else "empreinte différente : fichier modifié ou corrompu", media = good1)
            }
            if (j.optBoolean("interrupted")) lines += Line(null, label, "le téléphone s'est arrêté en pleine prise ; ce manifeste a été terminé au lancement suivant de l'app")
            // Ajoutée après coup, une « caméra avant » peut contenir n'importe quoi : ses empreintes ne prouvent alors rien sur cette prise.
            if (m.name.startsWith("manifest-avant") && journal.unknownAtTheEnd("morceaux-avant/", "manifest-avant.", "${session.name}-avant"))
                lines += Line(false, label, "arrivé après la fin de la prise, sans que le téléphone l'ait annoncé pendant : ne pas considérer comme une preuve")
            lines += checkTimestamp(m)
        }
        val others = session.walkTopDown().maxDepth(2).count { it.isFile && Receiver.OTHER in it.name }
        if (others > 0) lines += Line(null, Receiver.JOURNAL, "$others fichier(s) reçu(s) ensuite avec un contenu différent, gardé(s) à part (« autre-version ») ; seuls les premiers arrivés sont contrôlés ici")
        if (twice > 0) lines += Line(null, Receiver.JOURNAL, "$twice fichier(s) présent(s) à la fois chiffré(s) et en clair : seul le premier arrivé est contrôlé ici")
        return Report(session, lines).also { it.sealed = closed }
    }

    /** Horodatage RFC 3161 : l'empreinte datée doit être celle du manifeste, et la signature de l'autorité valide. */
    fun checkTimestamp(manifest: File): Line {
        val name = manifest.nameWithoutExtension + ".tsr"
        // Un téléphone volé peut envoyer un faux horodatage avant le vrai : le vrai est alors rangé à côté (voir Receiver.publish).
        val all = manifest.parentFile.listFiles { f -> f.isFile && (f.name == name || f.name.startsWith(name + Receiver.OTHER)) }.orEmpty().sortedBy { it.name }.take(50)
        if (all.isEmpty()) return Line(null, name, "pas d'horodatage certifié (pas de réseau en fin de prise ?)")
        val lines = all.map { checkTimestamp(manifest, it) }
        return lines.firstOrNull { it.ok == true } ?: lines.firstOrNull { it.ok == null } ?: lines.first()
    }

    private fun checkTimestamp(manifest: File, tsr: File): Line {
        return runCatching {
            val token = TimeStampResponse(tsr.readBytes()).timeStampToken ?: error("réponse sans jeton")
            val digest = MessageDigest.getInstance("SHA-256").digest(manifest.readBytes())
            if (!token.timeStampInfo.messageImprintDigest.contentEquals(digest)) return Line(false, tsr.name, "l'horodatage ne correspond pas à ce manifeste")
            val certs = token.certificates.getMatches(null).filterIsInstance<X509CertificateHolder>()
            val cert = certs.firstOrNull { token.sid.match(it) } ?: return Line(null, tsr.name, "daté du ${fmt(token.timeStampInfo.genTime)} ; certificat de l'autorité non inclus, signature à vérifier avec openssl")
            token.validate(JcaSimpleSignerInfoVerifierBuilder().build(cert))
            val date = fmt(token.timeStampInfo.genTime)
            if (trustedChain(cert, certs, token.timeStampInfo.genTime)) Line(true, tsr.name, "daté du $date par « ${cert.subject} », autorité reconnue")
            else Line(null, tsr.name, "daté du $date par « ${cert.subject} » ; signature valide, mais l'autorité n'est pas reconnue sur cet ordinateur. " +
                "Ajoutez son certificat racine (fichier .pem, par ex. cacert.pem de freetsa.org) dans ${tsaDir().path} pour la reconnaître.")
        }.getOrElse { Line(false, tsr.name, "horodatage invalide : ${it.message}") }
    }

    /** Dossier des certificats racines d'autorités d'horodatage ajoutés par l'utilisateur. */
    private fun tsaDir() = File(System.getProperty("user.home"), ".temoin/autorites")

    /** Chaîne de certificats de l'autorité jusqu'à une racine de confiance (Java, ou ajoutée par l'utilisateur). */
    private fun trustedChain(signer: X509CertificateHolder, all: List<X509CertificateHolder>, at: Date): Boolean = runCatching {
        val conv = org.bouncycastle.cert.jcajce.JcaX509CertificateConverter()
        val anchors = HashSet<java.security.cert.TrustAnchor>()
        val tmf = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as java.security.KeyStore?) }
        tmf.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().flatMap { it.acceptedIssuers.toList() }.forEach { anchors += java.security.cert.TrustAnchor(it, null) }
        val cf = java.security.cert.CertificateFactory.getInstance("X.509")
        tsaDir().listFiles { f -> f.name.endsWith(".pem") || f.name.endsWith(".crt") }.orEmpty().forEach { f ->
            f.inputStream().use { cf.generateCertificates(it) }.filterIsInstance<java.security.cert.X509Certificate>().forEach { anchors += java.security.cert.TrustAnchor(it, null) }
        }
        if (anchors.isEmpty()) return false
        val target = conv.getCertificate(signer)
        val params = java.security.cert.PKIXBuilderParameters(anchors, java.security.cert.X509CertSelector().apply { certificate = target }).apply {
            isRevocationEnabled = false; date = at // valable au moment de la signature, même si le certificat a expiré depuis
            addCertStore(java.security.cert.CertStore.getInstance("Collection", java.security.cert.CollectionCertStoreParameters(all.map { conv.getCertificate(it) })))
        }
        java.security.cert.CertPathBuilder.getInstance("PKIX").build(params)
        true
    }.getOrDefault(false)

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
<h2>${if (r.ok) "Résultat : aucune modification détectée" else if (r.lines.any { it.ok == false }) "Résultat : anomalies détectées" else "Résultat : contrôle incomplet, aucune vidéo n'a pu être vérifiée en entier"}</h2>
<table>$rows</table>
<p>Méthode : chaque morceau et le fichier complet portent une empreinte SHA-256, enchaînées dans manifest.json (chain_n = SHA-256(chain_{n-1} || empreinte_n)) ;
le manifeste est daté par une autorité d'horodatage RFC 3161. Vérification indépendante possible avec <code>sha256sum</code> et <code>openssl ts -verify</code>.</p></body></html>"""
        }
    }
}
