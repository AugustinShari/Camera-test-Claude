package org.temoin.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import java.util.Properties
import java.util.concurrent.Executors
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * Récepteur pair à pair : un petit serveur WebDAV en HTTPS sur le réseau local. Le téléphone y envoie
 * ses vidéos exactement comme vers un NAS (même code, déjà testé). Volontairement en écriture seule :
 * pas de suppression possible, comme sur le NAS (un téléphone saisi ne peut rien effacer).
 * Certificat auto-signé créé au premier lancement ; le téléphone l'approuve par son empreinte.
 */
class Receiver(private val configDir: File, private val log: (String) -> Unit) {
    private val props = Properties()
    private val propsFile = File(configDir, "recepteur.properties")
    private var server: HttpsServer? = null

    init {
        configDir.mkdirs()
        if (propsFile.exists()) propsFile.inputStream().use { props.load(it) }
        if (props.getProperty("password") == null) {
            val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
            val r = SecureRandom()
            props["password"] = (1..12).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
            props["user"] = "temoin"
            props["port"] = "8443"
            save()
        }
    }

    val user: String get() = props.getProperty("user")
    val password: String get() = props.getProperty("password")
    var port: Int
        get() = props.getProperty("port", "8443").toInt()
        set(v) { props["port"] = v.toString(); save() }
    var folder: File
        get() = File(props.getProperty("folder", File(System.getProperty("user.home"), "Témoin").path))
        set(v) { props["folder"] = v.path; save() }
    val running get() = server != null

    private fun save() = propsFile.outputStream().use { props.store(it, "Témoin – récepteur") }

    /** Certificat (créé une fois, gardé ensuite pour que l'empreinte approuvée sur le téléphone reste valable). */
    private fun keyStore(): Pair<KeyStore, CharArray> {
        val f = File(configDir, "recepteur.p12")
        val pass = (props.getProperty("kspass") ?: Base64.getEncoder().encodeToString(ByteArray(18).also { SecureRandom().nextBytes(it) })
            .also { props["kspass"] = it; save() }).toCharArray()
        val ks = KeyStore.getInstance("PKCS12")
        if (f.exists()) { f.inputStream().use { ks.load(it, pass) }; return ks to pass }
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val name = X500Name("CN=Témoin – ordinateur")
        val now = System.currentTimeMillis()
        val b = JcaX509v3CertificateBuilder(name, BigInteger(64, SecureRandom()), Date(now - 86_400_000), Date(now + 20L * 365 * 86_400_000), name, kp.public)
        b.addExtension(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.dNSName, "temoin.local")))
        val cert = JcaX509CertificateConverter().getCertificate(b.build(JcaContentSignerBuilder("SHA256withECDSA").build(kp.private)))
        ks.load(null, null)
        ks.setKeyEntry("temoin", kp.private, pass, arrayOf(cert))
        f.outputStream().use { ks.store(it, pass) }
        return ks to pass
    }

    /** Empreinte SHA-256, au même format que celle affichée par le téléphone. */
    fun fingerprint(): String {
        val (ks, _) = keyStore()
        val c = ks.getCertificate("temoin") as X509Certificate
        return MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString(":") { "%02X".format(it) }
    }

    /** Adresse à recopier sur le téléphone ; [tailscale] = joignable de partout (réseau Tailscale), sinon même Wi-Fi seulement. */
    data class Address(val url: String, val tailscale: Boolean)

    fun addresses(): List<Address> {
        val ips = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isMulticastAddress && !it.isAnyLocalAddress }
        val main = primary()
        val list = ips.map { Address("https://${it.hostAddress}:$port", isTailscale(it)) }.toMutableList()
        tailscaleName()?.let { list.add(0, Address("https://$it:$port", true)) }
        // Tailscale d'abord (marche partout), puis la carte réseau principale, puis les autres (machines virtuelles…).
        return list.distinctBy { it.url }
            .sortedBy { a -> if (a.tailscale) 0 else if (main != null && a.url.contains("//$main:")) 1 else 2 }.take(5)
    }

    /** Adresse utilisée pour sortir sur le réseau (aucun paquet n'est envoyé : UDP simplement « connecté »). */
    private fun primary(): String? = runCatching {
        java.net.DatagramSocket().use { it.connect(InetSocketAddress("192.0.2.1", 9)); it.localAddress.hostAddress }
    }.getOrNull()?.takeIf { it != "0.0.0.0" }

    companion object {
        /** Plage 100.64.0.0/10 utilisée par Tailscale. */
        fun isTailscale(a: java.net.InetAddress): Boolean {
            val b = a.address
            return b.size == 4 && (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64
        }

        /** Nom MagicDNS de cet ordinateur (ex. mon-pc.tail1234.ts.net), si la commande tailscale est disponible. */
        fun tailscaleName(): String? = listOf("tailscale", "C:\\Program Files\\Tailscale\\tailscale.exe",
            "/Applications/Tailscale.app/Contents/MacOS/Tailscale").firstNotNullOfOrNull { exe ->
            runCatching {
                val p = ProcessBuilder(exe, "status", "--json").redirectErrorStream(true).start()
                if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) { p.destroy(); return@runCatching null }
                val j = org.json.JSONObject(p.inputStream.bufferedReader().readText())
                j.optJSONObject("Self")?.optString("DNSName")?.trimEnd('.')?.takeIf { it.isNotBlank() && j.optString("BackendState") == "Running" }
            }.getOrNull()
        }
    }

    /** Code d'appairage à scanner avec le téléphone (adresses, identifiants, empreinte du certificat). */
    fun pairingCode(): String = org.temoin.PairingCode(user, password, fingerprint(), addresses().map { it.url }).encode()

    /** Nouveau mot de passe : les téléphones déjà reliés devront scanner à nouveau le QR code. */
    fun newPassword() { props.remove("password"); val a = "abcdefghjkmnpqrstuvwxyz23456789"; val r = SecureRandom()
        props["password"] = (1..12).map { a[r.nextInt(a.length)] }.joinToString(""); save() }

    var autoStart: Boolean
        get() = props.getProperty("autostart", "true").toBoolean()
        set(v) { props["autostart"] = v.toString(); save() }

    fun start() {
        if (server != null) return
        val (ks, pass) = keyStore()
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pass) }
        val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        val s = HttpsServer.create(InetSocketAddress(port), 0)
        s.httpsConfigurator = HttpsConfigurator(ctx)
        s.executor = Executors.newFixedThreadPool(4)
        s.createContext("/") { ex -> runCatching { handle(ex) }.onFailure { log("Erreur : ${it.message}"); runCatching { ex.sendResponseHeaders(500, -1) } }; ex.close() }
        s.start()
        server = s
        folder.mkdirs()
        log("Récepteur démarré sur le port $port, dossier ${folder.path}")
    }

    fun stop() { server?.stop(1); server = null; log("Récepteur arrêté") }

    private fun authorized(ex: HttpExchange): Boolean {
        val h = ex.requestHeaders.getFirst("Authorization") ?: return false
        if (!h.startsWith("Basic ")) return false
        val expected = Base64.getEncoder().encodeToString("$user:$password".toByteArray())
        return MessageDigest.isEqual(h.removePrefix("Basic ").trim().toByteArray(), expected.toByteArray())
    }

    /** Chemin demandé → fichier, sans jamais sortir du dossier de réception. */
    internal fun resolve(rawPath: String): File? {
        val root = folder.canonicalFile
        val rel = URLDecoder.decode(rawPath, "UTF-8").trimStart('/')
        if (rel.split('/').any { it == ".." }) return null
        val f = File(root, rel).canonicalFile
        return if (f == root || f.path.startsWith(root.path + File.separator)) f else null
    }

    private fun handle(ex: HttpExchange) {
        if (!authorized(ex)) {
            ex.responseHeaders.add("WWW-Authenticate", "Basic realm=\"Temoin\"")
            ex.sendResponseHeaders(401, -1); return
        }
        val f = resolve(ex.requestURI.rawPath) ?: run { ex.sendResponseHeaders(403, -1); return }
        when (ex.requestMethod.uppercase()) {
            "HEAD", "OPTIONS" -> { ex.responseHeaders.add("DAV", "1"); ex.sendResponseHeaders(200, -1) }
            "PROPFIND" -> {
                if (!f.exists()) { ex.sendResponseHeaders(404, -1); return }
                val depth = ex.requestHeaders.getFirst("Depth") ?: "1"
                val base = ex.requestURI.rawPath.let { if (it.endsWith("/")) it else "$it/" }
                val children = if (depth != "0" && f.isDirectory) f.listFiles().orEmpty().sortedBy { it.name } else emptyList()
                val xml = buildString {
                    append("""<?xml version="1.0" encoding="utf-8"?><D:multistatus xmlns:D="DAV:">""")
                    append(entry(base, f.isDirectory))
                    children.forEach { append(entry(base + java.net.URLEncoder.encode(it.name, "UTF-8").replace("+", "%20") + if (it.isDirectory) "/" else "", it.isDirectory)) }
                    append("</D:multistatus>")
                }.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/xml; charset=utf-8")
                ex.sendResponseHeaders(207, xml.size.toLong()); ex.responseBody.use { it.write(xml) }
            }
            "MKCOL" -> when {
                f.exists() -> ex.sendResponseHeaders(405, -1)
                f.parentFile?.isDirectory != true -> ex.sendResponseHeaders(409, -1)
                f.mkdir() -> ex.sendResponseHeaders(201, -1)
                else -> ex.sendResponseHeaders(500, -1)
            }
            "PUT" -> {
                if (f.isDirectory) { ex.sendResponseHeaders(405, -1); return }
                if (f.parentFile?.isDirectory != true) { ex.sendResponseHeaders(409, -1); return }
                val tmp = File(f.parentFile, ".${f.name}.reception")
                ex.requestBody.use { input -> java.io.FileOutputStream(tmp).use { out -> input.copyTo(out); out.fd.sync() } }
                if (!f.exists()) {
                    if (!tmp.renameTo(f)) { tmp.delete(); ex.sendResponseHeaders(500, -1); return }
                    ex.sendResponseHeaders(201, -1)
                    log("Reçu : ${f.relativeTo(folder.canonicalFile).path} (${f.length() / 1024} Ko)")
                    return
                }
                // Le fichier existe déjà. Écriture seule : on ne perd JAMAIS une version déjà reçue.
                if (sha256(tmp).contentEquals(sha256(f))) { tmp.delete(); ex.sendResponseHeaders(204, -1); return } // simple renvoi identique
                val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS", java.util.Locale.ROOT).format(Date())
                val mutable = f.name.startsWith("manifest") || f.name == "test-connexion.txt"
                if (mutable) {
                    // Manifeste mis à jour pendant la prise : l'ancienne version est gardée à côté, la nouvelle prend sa place.
                    f.renameTo(File(f.parentFile, ".versions-${f.name}.$stamp"))
                    if (!tmp.renameTo(f)) { tmp.delete(); ex.sendResponseHeaders(500, -1); return }
                    ex.sendResponseHeaders(204, -1)
                } else {
                    // Vidéo différente sous le même nom : gardée À CÔTÉ, l'originale reste intacte (un téléphone saisi ne peut rien écraser).
                    val alt = File(f.parentFile, "${f.name}.autre-version-$stamp")
                    if (!tmp.renameTo(alt)) { tmp.delete(); ex.sendResponseHeaders(500, -1); return }
                    ex.sendResponseHeaders(201, -1)
                    log("Attention : contenu différent reçu pour ${f.name}, gardé à part sous ${alt.name} (l'original est intact)")
                }
            }
            else -> ex.sendResponseHeaders(405, -1) // DELETE, MOVE… refusés : réception en écriture seule
        }
    }

    private fun sha256(f: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest()
    }

    private fun entry(href: String, dir: Boolean) =
        "<D:response><D:href>$href</D:href><D:propstat><D:prop><D:resourcetype>${if (dir) "<D:collection/>" else ""}</D:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
}
