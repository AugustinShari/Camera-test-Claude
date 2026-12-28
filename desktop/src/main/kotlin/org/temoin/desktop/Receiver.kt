package org.temoin.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsParameters
import com.sun.net.httpserver.HttpsServer
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.io.File
import java.io.IOException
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * Récepteur pair à pair : un petit serveur WebDAV en HTTPS. Le téléphone y envoie ses vidéos exactement comme vers un NAS,
 * par le Wi-Fi de la maison ou, de l'extérieur, par Tailscale.
 *
 * Volontairement en écriture seule : un téléphone volé ou saisi ne peut ni lire, ni lister, ni effacer, ni remplacer ce qui
 * est déjà arrivé, et ne peut déposer que des vidéos et leurs manifestes, dans le seul dossier « Temoin ».
 * Certificat auto-signé créé au premier lancement ; le téléphone n'accepte que lui (empreinte dans le QR code).
 *
 * Pensé pour un téléphone en mouvement : une connexion coupée net (4G perdue) est libérée au bout de 45 s au lieu
 * d'occuper le récepteur pour toujours, et un envoi interrompu ne laisse jamais de fichier incomplet.
 */
class Receiver(private val configDir: File, private val onReceived: (File) -> Unit = {}, private val log: (String) -> Unit) {
    /** Avis aux téléphones ; absent : le téléphone n'apprend les suppressions qu'à son ouverture. */
    var notices: Notices? = null
    /** Prises présentes ; null si leur dossier n'est pas là (disque débranché). */
    fun takesHere(): List<String>? = File(folder, ROOT).let { if (it.isDirectory) it.list()?.toList() else if (folder.isDirectory) emptyList() else null }
    private val props = Properties()
    private val propsFile = File(configDir, "recepteur.properties")
    private var server: HttpsServer? = null
    private var gate: Gate? = null

    init {
        configDir.mkdirs()
        // Mot de passe et certificat : lisibles par ce seul compte de l'ordinateur (sous Windows, le dossier personnel l'est déjà).
        runCatching { java.nio.file.Files.setPosixFilePermissions(configDir.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")) }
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
        get() = File(props.getProperty("folder", File(System.getProperty("user.home"), DEFAULT_FOLDER).path))
        set(v) {
            if (v != folder) props["folders-before"] = (before.filter { it.second != v } + (LocalDateTime.now() to folder)).takeLast(10).joinToString("\n") { (at, f) -> "$at\t${f.path}" }
            props["folder"] = v.path; save()
        }
    /** Dossiers de réception d'avant, et quand chacun a été quitté : leurs vidéos sont toujours sur cet ordinateur. */
    private val before get() = props.getProperty("folders-before").orEmpty().lines().mapNotNull { l -> runCatching { LocalDateTime.parse(l.substringBefore('\t')) to File(l.substringAfter('\t')) }.getOrNull() }
    /** Seulement pour une prise plus ancienne que le changement : un vieux disque réseau éteint ferait attendre celle que l'on est en train de filmer. */
    private fun has(take: String): Boolean {
        if (File(folder, "$ROOT/$take").isDirectory) return true
        val at = runCatching { LocalDateTime.parse(take.take(19), DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) }.getOrNull() ?: return false
        return before.any { (left, f) -> at < left && File(f, "$ROOT/$take").isDirectory }
    }
    val running get() = server != null

    private fun save() = replace(propsFile) { props.store(it, "Témoin – récepteur") }

    /** Écrit à côté puis remplace d'un coup : une panne de courant ne laisse jamais un réglage à moitié écrit (mot de passe perdu). */
    private fun replace(f: File, write: (java.io.OutputStream) -> Unit) {
        val tmp = File(f.parentFile, f.name + ".nouveau")
        java.io.FileOutputStream(tmp).use { write(it); it.flush(); it.fd.sync() }
        java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    /** Certificat (créé une fois, gardé ensuite pour que l'empreinte approuvée sur le téléphone reste valable). */
    @Synchronized
    private fun keyStore(): Pair<KeyStore, CharArray> {
        opened?.let { return it }
        val f = File(configDir, "recepteur.p12")
        val pass = (props.getProperty("kspass") ?: Base64.getEncoder().encodeToString(ByteArray(18).also { SecureRandom().nextBytes(it) })
            .also { props["kspass"] = it; save() }).toCharArray()
        val ks = KeyStore.getInstance("PKCS12")
        if (f.exists()) {
            // Bloqué un instant (antivirus, sauvegarde) n'est pas abîmé : le remplacer ferait refuser cet ordinateur par tous les téléphones déjà reliés.
            var bytes: ByteArray? = null; var last: IOException? = null
            for (i in 1..10) { try { bytes = f.readBytes(); break } catch (e: IOException) { last = e; Thread.sleep(300) } }
            if (bytes == null) throw IOException("le certificat de réception est bloqué par un autre logiciel (${last?.message})", last)
            try { ks.load(bytes.inputStream(), pass); return (ks to pass).also { opened = it } } catch (e: IOException) { /* contenu vraiment abîmé */ }
            f.renameTo(File(configDir, "recepteur-illisible.p12"))
            log("Certificat de réception illisible : un nouveau a été créé. Scannez à nouveau le QR code sur vos téléphones.")
        }
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val name = X500Name("CN=localhost")
        val now = System.currentTimeMillis()
        val b = JcaX509v3CertificateBuilder(name, BigInteger(64, SecureRandom()), Date(now - 86_400_000), Date(now + 20L * 365 * 86_400_000), name, kp.public)
        b.addExtension(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.dNSName, "localhost")))
        val cert = JcaX509CertificateConverter().getCertificate(b.build(JcaContentSignerBuilder("SHA256withECDSA").build(kp.private)))
        ks.load(null, null)
        ks.setKeyEntry("temoin", kp.private, pass, arrayOf(cert))
        replace(f) { ks.store(it, pass) }
        return (ks to pass).also { opened = it }
    }
    /** Certificat déjà lu : le même jusqu'à la fermeture du logiciel. */
    private var opened: Pair<KeyStore, CharArray>? = null

    /** Empreinte SHA-256, au même format que celle affichée par le téléphone. */
    fun fingerprint(): String {
        val (ks, _) = keyStore()
        val c = ks.getCertificate("temoin") as X509Certificate
        return MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString(":") { "%02X".format(it) }
    }

    /** Adresse à recopier sur le téléphone ; [tailscale] = joignable de partout (réseau Tailscale), sinon même Wi-Fi seulement. */
    data class Address(val url: String, val tailscale: Boolean)

    fun addresses(tailscaleName: String? = Tailscale.status().let { if (it.state == Tailscale.State.CONNECTED) it.name else null }): List<Address> {
        val ips = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<java.net.Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isMulticastAddress && !it.isAnyLocalAddress }
        val main = primary()
        val list = ips.map { Address("https://${it.hostAddress}:$port", isTailscale(it)) }.toMutableList()
        // Le nom Tailscale ne sert que sans adresse 100.x (elle ne change jamais) : le chercher crierait le nom de l'ordinateur à tout le Wi-Fi quand
        // Tailscale est coupé, et un nom, contrairement à l'adresse, peut être redonné à une autre machine.
        if (list.none { it.tailscale }) tailscaleName?.let { list.add(0, Address("https://$it:$port", true)) }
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

        /** « Témoin », ou sans accent si le système ne les accepte pas (petit serveur sans réglage de langue). */
        private val DEFAULT_FOLDER = if (runCatching { File("Témoin").toPath() }.isSuccess) "Témoin" else "Temoin"
        /** Seul dossier où le téléphone peut écrire (même nom que sur un NAS). */
        const val ROOT = "Temoin"
        /** Journal d'arrivée de chaque enregistrement, tenu par l'ordinateur : le téléphone ne peut pas l'écrire. */
        const val JOURNAL = "journal-reception.txt"
        const val END_MARK = "fin de prise"
        const val OTHER = ".autre-version-"
        /** Déposé par le téléphone quand il n'a plus cette vidéo : la copie d'ici est la seule connue. */
        const val NOTICE_ADDRESS = "avis-telephone.json"
        const val GONE = "retiree-du-telephone.txt"
        private const val TMP = ".reception"
        /** Large : c'est le portier ([Gate]) qui limite les connexions, appareil par appareil. */
        private const val MAX_CONNECTIONS = 1000
        /** Assez long pour une 4G très lente : tant que quelque chose arrive, même peu, la connexion est gardée. */
        private const val SILENCE_S = 45L
        private const val SPACE_RESERVE = 500L * 1024 * 1024
        private const val LOOK_EVERY = 1L shl 20
        private val NAME = Regex("[\\p{L}\\p{N}][\\p{L}\\p{N} ._()-]*")
        private val FILE = Regex("(?!manifest).+\\.mp4(\\.age)?|manifest(-avant)?\\.(json|tsr)")
        /** Sous-dossiers et noms exacts employés par l'app : un nom approchant pourrait se faire passer pour un vrai morceau. */
        private val SESSION = Regex("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}(_[a-z0-9]{4,16})?")
        private val SUBS = setOf("morceaux", "morceaux-avant", "version-legere", "light")
        private val PIECE = Regex("seg_\\d{6}\\.mp4(\\.age)?|manifest\\.(json|tsr)")
        private val RESERVED = setOf("CON", "PRN", "AUX", "NUL") + (0..9).flatMap { listOf("COM$it", "LPT$it") }

        init {
            // À poser avant la première utilisation du serveur intégré de Java.
            if (System.getProperty("jdk.httpserver.maxConnections") == null) System.setProperty("jdk.httpserver.maxConnections", MAX_CONNECTIONS.toString())
            // La fin d'un envoi refusé est lue par [answer], sous surveillance : pas par le serveur, qui attendrait sans limite.
            if (System.getProperty("sun.net.httpserver.drainAmount") == null) System.setProperty("sun.net.httpserver.drainAmount", "65536")
        }
    }

    /** Code d'appairage à scanner avec le téléphone (adresses, identifiants, empreinte du certificat). */
    fun pairingCode(addresses: List<Address> = addresses()): String = org.temoin.PairingCode(user, password, fingerprint(), addresses.map { it.url }).encode()

    /** Nouveau mot de passe : les téléphones déjà reliés devront scanner à nouveau le QR code. */
    fun newPassword() { props.remove("password"); val a = "abcdefghjkmnpqrstuvwxyz23456789"; val r = SecureRandom()
        props["password"] = (1..12).map { a[r.nextInt(a.length)] }.joinToString(""); save(); notices?.forgetAll() }

    var autoStart: Boolean
        get() = props.getProperty("autostart", "true").toBoolean()
        set(v) { props["autostart"] = v.toString(); save() }

    /** Une requête en cours : [waitingSince] = attente de données du téléphone depuis cet instant (0 = travail local, jamais interrompu). */
    private class Work(val thread: Thread) { @Volatile var waitingSince = System.nanoTime() }
    private val works = ConcurrentHashMap<Thread, Work>()
    private var pool: ExecutorService? = null
    private var guard: Thread? = null

    @Synchronized
    fun start() {
        if (server != null) return
        val (ks, pass) = keyStore()
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pass) }
        val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        val s = HttpsServer.create(InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 512) // joignable seulement par le portier
        s.httpsConfigurator = object : HttpsConfigurator(ctx) {
            override fun configure(params: HttpsParameters) { params.setSSLParameters(ctx.defaultSSLParameters.apply { protocols = arrayOf("TLSv1.3") }) }
        }
        // Plus de fils que de connexions autorisées (voir init) : aucune demande n'est jamais refusée faute de fil libre.
        val threads = ThreadPoolExecutor(0, MAX_CONNECTIONS + 16, 30, TimeUnit.SECONDS, SynchronousQueue()) { r -> Thread(r, "reception").apply { isDaemon = true } }
        s.executor = Executor { task ->
            threads.execute {
                val w = Work(Thread.currentThread()); works[w.thread] = w
                try { task.run() } finally { works.remove(w.thread) }
            }
        }
        s.createContext("/") { ex ->
            val w = works[Thread.currentThread()]; w?.waitingSince = 0
            try { handle(ex, w) } catch (e: DiskError) {
                log("Écriture impossible sur ${folder.path} : ${e.message}. Les vidéos attendent sur le téléphone.")
                runCatching { answer(ex, w, 507) }
            } catch (e: Exception) {
                // Connexion perdue pendant l'envoi : normal avec un téléphone en mouvement, il recommencera tout seul.
                if (e !is IOException) log("Erreur : ${e.message}")
                runCatching { answer(ex, w, 500) }
            }
            w?.waitingSince = System.nanoTime()
            ex.close()
        }
        gate = try { Gate(port, s.address.port, log = log) } catch (e: IOException) { threads.shutdownNow(); throw e } // port déjà pris : à dire à l'utilisateur
        s.start()
        server = s; pool = threads
        // Dossier créé par nous : les autres comptes de cet ordinateur n'ont pas à voir vos vidéos. Un dossier choisi par l'utilisateur garde ses droits.
        if (folder.mkdirs()) runCatching { java.nio.file.Files.setPosixFilePermissions(folder.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")) }
        val since = System.currentTimeMillis()
        guard = Thread({
            // Le port est à nous : aucun autre récepteur n'écrit ici, les restes d'anciens envois interrompus peuvent partir.
            runCatching { File(folder, ROOT).walkTopDown().maxDepth(3).filter { it.isFile && it.name.startsWith(".") && it.name.endsWith(TMP) && it.lastModified() < since - 60_000 }.forEach { it.delete() } }
            // Mémoire saturée ou autre imprévu : la surveillance continue, c'est elle qui relance la réception.
            while (!Thread.currentThread().isInterrupted) try { watch(); break } catch (e: InterruptedException) { break } catch (e: Throwable) { runCatching { Thread.sleep(1_000) }.onFailure { Thread.currentThread().interrupt() } }
        }, "surveillant").apply { isDaemon = true; start() }
        log("Prêt à recevoir (port $port), dossier ${folder.path}")
    }

    @Synchronized
    fun stop() {
        guard?.interrupt(); guard = null
        gate?.close(); gate = null
        server?.stop(1); pool?.shutdownNow(); pool = null
        synchronized(publishLock) { flushJournals() }
        if (server != null) log("Réception arrêtée")
        server = null
    }

    /** Ferme les connexions muettes depuis trop longtemps (y compris pendant l'établissement de la connexion sécurisée). */
    private fun watch() {
        var checked = System.nanoTime(); var failures = 0
        while (!Thread.currentThread().isInterrupted) {
            try { Thread.sleep(minOf(2_000, checkEveryMs)) } catch (e: InterruptedException) { return }
            val now = System.nanoTime()
            for (w in works.values) { val t = w.waitingSince; if (t != 0L && now - t > silenceS * 1_000_000_000L) w.thread.interrupt() } // interrompre un fil ferme sa connexion
            if (now - checked > checkEveryMs * 1_000_000L) {
                checked = System.nanoTime(); synchronized(publishLock) { flushJournals() }
                if (answers()) failures = 0 else if (++failures >= 2) { Thread({ restart() }, "relance").apply { isDaemon = true; start() }; return }
            }
        }
    }

    /** Le serveur peut s'arrêter sans prévenir (mémoire de l'ordinateur saturée) alors que la fenêtre dirait encore « Prêt à recevoir » : le vérifier vraiment. */
    internal var checkEveryMs = 60_000L
    private fun answers(): Boolean = runCatching {
        val port = server?.address?.port ?: return true
        val own = object : javax.net.ssl.X509TrustManager { // seulement lui-même : le mot de passe ne part jamais vers un autre programme
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = throw UnsupportedOperationException(); override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) { if (MessageDigest.getInstance("SHA-256").digest(c[0].encoded).joinToString(":") { "%02X".format(it) } != fingerprint()) throw java.security.cert.CertificateException("autre certificat") }
        }
        val plain = java.net.Socket(); plain.soTimeout = 15_000
        plain.use {
            plain.connect(InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port), 5_000)
            SSLContext.getInstance("TLS").apply { init(null, arrayOf(own), null) }.socketFactory.createSocket(plain, "localhost", port, true).use { s ->
                s.getOutputStream().apply { write("HEAD / HTTP/1.1\r\nHost: localhost\r\nAuthorization: Basic ${Base64.getEncoder().encodeToString("$user:$password".toByteArray())}\r\nConnection: close\r\n\r\n".toByteArray()); flush() }
                s.getInputStream().read() == 'H'.code
            }
        }
    }.getOrDefault(false)

    private fun restart() {
        log("La réception ne répondait plus : elle est relancée.")
        stop()
        for (i in 1..30) { val e = runCatching { start() }.exceptionOrNull() ?: return; if (i == 1) log("Relance impossible pour l'instant : ${e.message}"); Thread.sleep(2_000) }
    }

    private class DiskError(cause: IOException) : Exception(cause.message, cause)

    /** Adresse réelle de l'appareil (le serveur ne voit que le portier). */
    private fun from(ex: HttpExchange): String = ex.remoteAddress.let { gate?.origin(it.port) ?: it.address.hostAddress }

    private val refused = ConcurrentHashMap<String, Int>()
    private fun refused(ex: HttpExchange) {
        val ip = from(ex)
        if (refused.size > 1000) refused.clear()
        val n = refused.merge(ip, 1, Int::plus)!!
        if (n > 5) Thread.sleep(1000) // ralentit celui qui essaie des mots de passe à la chaîne
        if (n == 5 || n % 1000 == 0) log("Attention : $n demandes refusées depuis $ip (mauvais mot de passe). Si c'est votre téléphone, scannez à nouveau le QR code.")
    }

    private fun authorized(ex: HttpExchange): Boolean {
        val h = ex.requestHeaders.getFirst("Authorization") ?: return false
        if (!h.startsWith("Basic ")) return false
        val expected = Base64.getEncoder().encodeToString("$user:$password".toByteArray())
        return MessageDigest.isEqual(h.removePrefix("Basic ").trim().toByteArray(), expected.toByteArray())
    }

    /** Chemin demandé → fichier, sans jamais sortir du dossier de réception. */
    internal fun resolve(rawPath: String): File? {
        val root = folder.canonicalFile
        val rel = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrElse { return null }.trimStart('/')
        if (rel.split('/').any { it == ".." || it.length > 250 } || rel.any { it < ' ' }) return null
        val f = runCatching { File(root, rel).canonicalFile }.getOrElse { return null }
        if (!f.toPath().startsWith(root.toPath())) return null // en comparant des dossiers, pas des textes : « E:\\ » finit déjà par une barre
        // Le nom obtenu doit être celui qui a été demandé. Windows accepte aussi des noms courts, qu'il fabrique lui-même (« 2026-1~1 »), ou d'autres
        // majuscules : ils désigneraient la prise d'un autre téléphone sans en connaître le tirage au sort.
        return f.takeIf { root.toPath().relativize(f.toPath()).map { it.toString() }.filter { it.isNotEmpty() } == rel.split('/').filter { it.isNotEmpty() } }
    }

    /** Nom acceptable : ni fichier caché (réservés au récepteur), ni caractère spécial, ni nom réservé de Windows. */
    private fun goodName(n: String) = n.length in 1..120 && n.matches(NAME) && !n.startsWith(".") && !n.endsWith(".") &&
        n.substringBefore('.').uppercase() !in RESERVED

    /** Dossiers autorisés : Temoin/<prise>/<sous-dossier>. Fichiers : vidéos et manifestes seulement (jamais de programme ni de page web). */
    private fun allowed(rel: List<String>, file: Boolean): Boolean {
        if (rel.isEmpty() || rel[0] != ROOT || rel.size > 4 || !rel.all(::goodName)) return false
        // Nom d'une prise tel que l'app l'écrit : un autre (« … - camera avant ») ferait passer une vidéo pour la suite d'une vraie prise.
        if (rel.size >= 2 && !(file && rel.size == 2) && !rel[1].matches(SESSION)) return false
        if (rel.size >= 3 && !(file && rel.size == 3) && rel[2] !in SUBS) return false
        return if (!file) rel.size <= 3 else when (rel.size) { 4 -> rel[3].matches(PIECE); 3 -> rel[2].matches(FILE) || rel[2] == GONE; 2 -> rel[1] == "test-connexion.txt"; else -> false }
    }

    internal var silenceS = SILENCE_S

    /**
     * Réponse à un envoi. Refusé (disque plein…), sa fin est d'abord lue, sinon la connexion est cassée et le téléphone ne voit pas la raison.
     * Un téléphone lent mais présent garde sa place ; un appareil muet la perd après 45 s, comme pour tout envoi. Un inconnu n'a droit qu'à peu.
     */
    private fun answer(ex: HttpExchange, w: Work?, code: Int) {
        if (code >= 400) {
            val stranger = code == 401; var left = if (stranger) 8L shl 20 else 32L shl 20
            val end = System.nanoTime() + (if (stranger) silenceS else 300L) * 1_000_000_000L; val b = ByteArray(1 shl 16)
            try { while (left > 0 && System.nanoTime() < end) { w?.waitingSince = System.nanoTime(); val k = ex.requestBody.read(b); if (k < 0) break; left -= k } } catch (e: IOException) { /* parti */ }
        }
        w?.waitingSince = System.nanoTime()
        ex.sendResponseHeaders(code, -1)
    }

    private fun handle(ex: HttpExchange, w: Work?) {
        if (!authorized(ex)) {
            refused(ex)
            ex.responseHeaders.add("WWW-Authenticate", "Basic realm=\"Temoin\"")
            answer(ex, w, 401); return
        }
        gate?.let { g -> g.origin(ex.remoteAddress.port)?.let(g::trust) }
        ex.responseHeaders.add("X-Temoin-Assemble", "1") // cet ordinateur recolle lui-même les morceaux
        val f = resolve(ex.requestURI.rawPath) ?: run { answer(ex, w, 403); return }
        val rel = f.relativeTo(folder.canonicalFile).invariantSeparatorsPath.split('/').filter { it.isNotEmpty() }
        when (ex.requestMethod.uppercase()) {
            "HEAD", "OPTIONS" -> {
                // Disque débranché, dossier renommé : rien ne serait gardé. À dire avant de filmer, pas après.
                if (!folder.isDirectory) { warn("Dossier de réception introuvable : ${folder.path}. Rien ne peut arriver. Rebranchez le disque, ou choisissez un autre dossier."); ex.sendResponseHeaders(503, -1); return }
                // Le téléphone demande des nouvelles : lui dire si c'est la peine d'envoyer.
                if (folder.usableSpace < SPACE_RESERVE + 32L * 1024 * 1024) ex.responseHeaders.add("X-Temoin-Disque", "plein")
                // « Cette prise est-elle toujours là ? » Son nom se termine par un tirage au sort : qui ne l'a pas filmée ne peut pas le demander.
                if (rel.size == 2 && rel[0] == ROOT && rel[1].matches(SESSION)) ex.responseHeaders.add("X-Temoin-Prise", if (has(rel[1])) "gardee" else "absente")
                notices?.let { ex.responseHeaders.add("X-Temoin-Avis", it.key) }
                ex.responseHeaders.add("DAV", "1"); ex.sendResponseHeaders(200, -1)
            }
            "PROPFIND" -> {
                // Seul le dossier Temoin est montré : un téléphone volé n'apprend pas quels enregistrements sont ici.
                if (rel.isNotEmpty() && rel != listOf(ROOT)) { ex.sendResponseHeaders(403, -1); return }
                if (!f.exists()) { ex.sendResponseHeaders(404, -1); return }
                val base = ex.requestURI.rawPath.let { if (it.endsWith("/")) it else "$it/" }
                val xml = buildString {
                    append("""<?xml version="1.0" encoding="utf-8"?><D:multistatus xmlns:D="DAV:">""")
                    append(entry(base, true))
                    if (rel.isEmpty() && ex.requestHeaders.getFirst("Depth") != "0" && File(f, ROOT).isDirectory) append(entry("$base$ROOT/", true))
                    append("</D:multistatus>")
                }.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/xml; charset=utf-8")
                ex.sendResponseHeaders(207, xml.size.toLong()); ex.responseBody.use { it.write(xml) }
            }
            "MKCOL" -> when {
                f.isDirectory -> ex.sendResponseHeaders(405, -1)
                !allowed(rel, file = false) -> ex.sendResponseHeaders(403, -1)
                f.parentFile?.isDirectory != true -> ex.sendResponseHeaders(409, -1)
                f.mkdir() -> { if (rel.size == 2) log("Nouvel enregistrement : ${rel[1]}"); ex.sendResponseHeaders(201, -1) }
                f.isDirectory -> ex.sendResponseHeaders(405, -1) // créé à l'instant par une autre connexion
                else -> ex.sendResponseHeaders(500, -1)
            }
            "PUT" -> {
                if (rel == listOf(ROOT, NOTICE_ADDRESS)) { answer(ex, w, noticeAddress(ex, w)); return }
                if (!allowed(rel, file = true)) { answer(ex, w, 403); return }
                if (f.isDirectory) { answer(ex, w, 405); return }
                if (f.parentFile?.isDirectory != true) { answer(ex, w, 409); return }
                answer(ex, w, receive(ex, f, w))
            }
            else -> answer(ex, w, 405) // GET, DELETE, MOVE… refusés : réception en écriture seule
        }
    }

    /** Adresse où prévenir ce téléphone : rangée dans les réglages, jamais dans le dossier des vidéos. */
    private fun noticeAddress(ex: HttpExchange, w: Work?): Int {
        val n = notices ?: return 403
        if ((ex.requestHeaders.getFirst("Content-Length")?.toLongOrNull() ?: return 411) !in 1..2_000) return 413
        w?.waitingSince = System.nanoTime(); val b = ex.requestBody.readNBytes(2_001); w?.waitingSince = 0
        return if (n.register(b)) 204 else 400
    }

    /** Reçoit un fichier en entier, puis le publie sous son nom d'un seul coup. Renvoie le code HTTP. */
    private fun receive(ex: HttpExchange, f: File, w: Work?): Int {
        val length = ex.requestHeaders.getFirst("Content-Length")?.toLongOrNull()?.takeIf { it >= 0 } ?: return 411
        val shape = if (f.name.endsWith(".json")) Manifests() else null
        if (f.name == GONE && length > 1000) return 413
        if (length > (if (shape != null) Manifests.MAX_BYTES else if (f.name.endsWith(".tsr")) 1L shl 20 else Long.MAX_VALUE)) return 413
        // La vraie place, regardée au départ puis à chaque mégaoctet : une taille seulement annoncée ne prend la place de personne, et plusieurs envois à la
        // fois ne remplissent pas le disque jusqu'au bout.
        fun full(more: Long) = (f.parentFile.usableSpace - more < SPACE_RESERVE).also {
            if (it) warn("Disque presque plein : les vidéos attendent sur le téléphone. Faites de la place sur ${folder.path}.")
        }
        if (full(length)) return 507
        val known = password
        // Nom provisoire unique : après une coupure, l'ancien envoi et le nouveau peuvent se chevaucher sans se mélanger.
        val tmp = File(f.parentFile, ".${f.name}.${java.lang.Long.toHexString(rng.nextLong())}$TMP")
        var n = 0L; var looked = 0L
        try {
            val md = MessageDigest.getInstance("SHA-256")
            java.io.FileOutputStream(tmp).use { out ->
                val b = ByteArray(1 shl 16); val input = ex.requestBody
                while (true) { w?.waitingSince = System.nanoTime(); val k = input.read(b); w?.waitingSince = 0; if (password != known) return 401 // changé pendant cet envoi : le téléphone volé s'arrête tout de suite
                    if (k < 0) break; if (n + k > length) return 400; if (shape?.accept(b, k) == false) return 413; try { out.write(b, 0, k) } catch (e: IOException) { throw DiskError(e) }; md.update(b, 0, k); n += k
                    if (n - looked >= LOOK_EVERY) { looked = n; if (full(0)) return 507 } }
                try { out.fd.sync() } catch (e: IOException) { throw DiskError(e) } // sur le disque avant de confirmer au téléphone (qui peut alors l'effacer)
            }
            // Manifeste coupé en route ou mal formé : inutilisable, et le garder ferait croire à une falsification. Le téléphone le renverra.
            if (n != length || shape != null && Manifests.read(tmp) == null) return 400
            return synchronized(publishLock) { publish(f, tmp, md.digest(), n, from(ex)) }
        } finally { tmp.delete() }
    }
    /** Ce qui empêche de recevoir se dit une fois par minute, pas à chaque demande. */
    @Synchronized private fun warn(m: String) { if (m != warning || System.nanoTime() - warned > 60_000_000_000L) { warned = System.nanoTime(); warning = m; log(m) } }

    /**
     * Publie un fichier reçu en entier. Règle : ce qui est arrivé en premier n'est jamais remplacé. Seule exception, le manifeste
     * qui s'allonge pendant la prise, et seulement s'il reprend à l'identique tout ce que le précédent annonçait. Tout le reste est
     * gardé à côté : un téléphone volé, qui connaît le mot de passe, ne peut ni effacer ni réécrire ce qu'il a déjà envoyé.
     */
    private fun publish(f: File, tmp: File, sha: ByteArray, bytes: Long, from: String): Int {
        val test = f.name == "test-connexion.txt" || f.name == GONE
        val manifest = f.name.startsWith("manifest") && f.name.endsWith(".json")
        var code = 201; var why = ""; var dst = f
        fun aside() = File(f.parentFile, "${f.name}$OTHER${java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS", java.util.Locale.ROOT).format(Date())}")
        val new = if (manifest) Manifests.read(tmp) ?: return 400 else null
        val session = generateSequence(f.parentFile) { it.parentFile }.firstOrNull { it.parentFile?.name == ROOT }
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun rel(x: File) = x.relativeTo(session!!).invariantSeparatorsPath
        /** Ce que le manifeste reçu annonce : relu plus tard pour départager ce qui se contredit. */
        fun said() = runCatching { Manifests.read(if (tmp.isFile) tmp else f)!!.let { j -> "  (${j.getJSONArray("segments").length()} morceaux inscrits${if (j.has("finishedAtMs")) ", $END_MARK" else ""})" } }.getOrDefault("")
        fun note(x: File) = runCatching {
            write(File(session!!, JOURNAL), "%s\t%s\t%d octets\tsha256=%s\tdepuis %s%s\n".format(java.util.Locale.ROOT,
                java.time.OffsetDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS), rel(x), bytes, hex(sha), from, if (manifest && x == f) said() else why))
        }
        if (new != null && !(Manifests.sound(new, Manifests.prefix(f.parentFile.name, f.name) ?: return 403) && new.optString("session", session?.name) == session?.name)) {
            // Jamais écrit par l'app. Gardé pour ne rien perdre, mais il ne compte pas : il rendrait suspecte une vidéo intacte.
            dst = aside(); why = "  (manifeste incohérent, mis à part)"; log("Attention : manifeste incohérent reçu pour ${f.parentFile.name}, gardé à part")
        } else if (f.exists()) {
            if (f.length() == bytes && sha256(f).contentEquals(sha)) {
                // Simple renvoi identique (confirmation perdue en route). Le journal a pu perdre sa ligne dans une coupure de courant : la remettre.
                if (!test && session != null && Journal(session).let { !it.empty && hex(sha) !in it.noted(rel(f)) }) note(f)
                return 204
            }
            // Liste moins longue que celle déjà là, confirmation perdue en route : rien de nouveau, et rien de suspect.
            if (manifest && continues(tmp, f)) return 204
            if (test || manifest && continues(f, tmp)) code = 204
            else {
                dst = aside()
                why = "  (contenu différent de l'original, qui reste intact)"
                log("Attention : contenu différent reçu pour ${f.name}, gardé à part sous ${dst.name} (l'original est intact)")
            }
        }
        // Journal tenu par l'ordinateur, que le téléphone ne peut pas modifier : ordre et heure d'arrivée, empreinte de chaque fichier. Écrit avant que
        // le fichier ne prenne son nom : après une coupure, un manifeste absent du journal passerait pour modifié sur cet ordinateur.
        if (!test) note(dst)
        runCatching { java.nio.file.Files.move(tmp.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            .onFailure { return 500 }
        // Le nom aussi doit être sur le disque avant de confirmer (coupure de courant). Windows s'en charge lui-même.
        runCatching { java.nio.channels.FileChannel.open(f.parentFile.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) } }
        onReceived(dst)
        return code
    }

    /** Vrai si le manifeste [new] ne fait que prolonger [old] : tout ce qui était inscrit (nom, empreinte, position, durée, date) y est à l'identique. Une prise terminée ne change plus. */
    private fun continues(old: File, new: File): Boolean = runCatching {
        val a = Manifests.read(old)!!; val b = Manifests.read(new)!!
        fun prefix(key: String): Boolean {
            val x = a.optJSONArray(key) ?: return true; val y = b.optJSONArray(key) ?: return false
            return y.length() >= x.length() && (0 until x.length()).all { x.getJSONObject(it).similar(y.getJSONObject(it)) }
        }
        !a.has("finishedAtMs") && (!a.has("tracks") || a.getJSONArray("tracks").similar(b.opt("tracks"))) && a.optString("session") == b.optString("session") && a.optString("variant") == b.optString("variant") && prefix("segments") && prefix("complete")
    }.getOrDefault(false)

    /** Lignes de journal pas encore écrites : disque plein un instant, ou journal ouvert dans un programme qui le bloque (Windows). Elles partent avec la suivante. */
    private val unwritten = LinkedHashMap<File, StringBuilder>()
    private fun write(journal: File, line: String) {
        unwritten.getOrPut(journal) { StringBuilder() }.append(line); flushJournals()
    }
    private fun flushJournals() = unwritten.entries.removeIf { (f, text) ->
        val done = runCatching { java.io.FileOutputStream(f, true).use { it.write(text.toString().toByteArray()); it.fd.sync() } }.isSuccess
        if (!done && !text.startsWith("\n")) text.insert(0, "\n") // une ligne coupée en route ne doit pas se mêler à la suivante
        done || f.parentFile?.isDirectory != true
    }

    private val publishLock = Any()
    private val rng = SecureRandom()
    private var warned = 0L; private var warning = ""

    private fun sha256(f: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest()
    }

    private fun entry(href: String, dir: Boolean) =
        "<D:response><D:href>$href</D:href><D:propstat><D:prop><D:resourcetype>${if (dir) "<D:collection/>" else ""}</D:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
}
