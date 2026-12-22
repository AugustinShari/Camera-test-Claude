package org.temoin

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Certificats auto-signés des NAS (Synology, QNAP…) : au lieu de couper la vérification, l'app
 * fait confiance à UN certificat précis, identifié par son empreinte SHA-256, que l'utilisateur
 * a vérifiée. Si le certificat change (ou si quelqu'un s'interpose), la connexion est refusée.
 */
object Tls {
    fun fingerprint(c: X509Certificate) = MessageDigest.getInstance("SHA-256").digest(c.encoded)
        .joinToString(":") { "%02X".format(it) }

    /** Autorités reconnues par Android (remplacées sur le banc d'essai). */
    @Volatile internal var systemTrust: () -> X509TrustManager = { TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509TrustManager>().first() }

    /**
     * Connexions surveillées par le système : sans AUCUN accusé de réception pendant [deadMs], la connexion est déclarée morte
     * et l'envoi repart aussitôt sur une neuve. Sans cela, après une coupure muette (tunnel, ascenseur), Android attend des
     * réémissions de plus en plus espacées : jusqu'à 30 s perdues alors que le réseau est déjà revenu.
     * Un réseau lent mais vivant n'est jamais coupé, puisque les accusés de réception continuent d'arriver.
     */
    class WatchedSockets(private val deadMs: Int) : javax.net.SocketFactory() {
        override fun createSocket(): Socket = Socket().also { s -> runCatching { watch(s, deadMs) } }
        override fun createSocket(host: String, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = createSocket().apply { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: InetAddress, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = createSocket().apply { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port)) }
        override fun equals(other: Any?) = other is WatchedSockets && other.deadMs == deadMs
        override fun hashCode() = deadMs
    }

    /** Réglage d'une connexion auprès du système (remplacé sur le banc d'essai, qui n'est pas un téléphone). */
    @Volatile internal var watch: (Socket, Int) -> Unit = { s, deadMs ->
        s.tcpNoDelay = true // crée la connexion système, pas encore ouverte
        s.keepAlive = true
        ParcelFileDescriptor.fromSocket(s).use { p ->
            fun set(option: Int, value: Int) = runCatching { Os.setsockoptInt(p.fileDescriptor, OsConstants.IPPROTO_TCP, option, value) }
            set(OsConstants.TCP_USER_TIMEOUT, deadMs)
            // Pendant l'attente d'une réponse, rien ne part : une petite sonde vérifie que le chemin est toujours là.
            set(TCP_KEEPIDLE, (deadMs / 2000).coerceAtLeast(2)); set(TCP_KEEPINTVL, 2); set(TCP_KEEPCNT, 3)
        }
    }
    private const val TCP_KEEPIDLE = 4; private const val TCP_KEEPINTVL = 5; private const val TCP_KEEPCNT = 6 // constantes de Linux

    /**
     * Un appareil qui prend l'adresse de l'ordinateur, accepte la connexion puis se tait, la bloquerait le temps d'attente d'une réponse (90 s).
     * Pendant la présentation des certificats, 15 s de silence suffisent pour essayer ailleurs ; OkHttp remet ensuite l'attente normale.
     */
    private class HurriedHandshake(private val f: javax.net.ssl.SSLSocketFactory) : javax.net.ssl.SSLSocketFactory() {
        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
            s.soTimeout = s.soTimeout.let { if (it == 0) HANDSHAKE_MS else minOf(it, HANDSHAKE_MS) }
            return f.createSocket(s, host, port, autoClose)
        }
        override fun getDefaultCipherSuites(): Array<String> = f.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = f.supportedCipherSuites
        override fun createSocket(host: String, port: Int): Socket = f.createSocket(host, port)
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket = f.createSocket(host, port, local, localPort)
        override fun createSocket(host: InetAddress, port: Int): Socket = f.createSocket(host, port)
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket = f.createSocket(host, port, local, localPort)
    }
    @Volatile internal var HANDSHAKE_MS = 15_000

    /**
     * Client HTTP : certificats reconnus par Android, ou, si un certificat a été approuvé ([pin]), celui-là et aucun autre. [renewable] (NAS) :
     * aussi un certificat qu'Android reconnaît pour ce nom exact. Un NAS joint par son nom public en change seul tous les deux ou trois mois.
     */
    fun client(pin: String, renewable: Boolean = false, timeoutS: Long = 90, connectTimeoutS: Long = 6, deadMs: Int = 7_000): OkHttpClient {
        val b = OkHttpClient.Builder().connectTimeout(connectTimeoutS, TimeUnit.SECONDS).socketFactory(WatchedSockets(deadMs))
            .writeTimeout(timeoutS, TimeUnit.SECONDS).readTimeout(timeoutS, TimeUnit.SECONDS).retryOnConnectionFailure(true)
            // Jamais de redirection : un envoi redirigé devient une simple lecture de page web, dont la réponse « 200 » passerait pour une vidéo bien reçue.
            .followRedirects(false).followSslRedirects(false)
        if (pin.isBlank()) return b.build()
        val sys = systemTrust()
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = sys.checkClientTrusted(chain, authType)
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                if (chain.isNotEmpty() && fingerprint(chain[0]).equals(pin, true)) return
                if (renewable && runCatching { sys.checkServerTrusted(chain, authType) }.isSuccess) return // et le nom est contrôlé plus bas
                throw CertificateException("autre certificat que celui approuvé")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = sys.acceptedIssuers
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), null) }
        val names = okhttp3.internal.tls.OkHostnameVerifier
        return b.sslSocketFactory(HurriedHandshake(ctx.socketFactory), tm)
            .hostnameVerifier { host, session ->
                // Un certificat auto-signé ne porte pas l'adresse IP du NAS : on accepte s'il s'agit du certificat épinglé.
                val leaf = session.peerCertificates.firstOrNull() as? X509Certificate
                leaf != null && (fingerprint(leaf).equals(pin, true) || renewable && names.verify(host, leaf))
            }.build()
    }

    /**
     * Lit le certificat présenté par le serveur, SANS rien lui envoyer d'autre qu'une requête vide,
     * pour que l'utilisateur puisse comparer son empreinte avec celle affichée par le NAS.
     */
    fun probe(url: String): Pair<String, String>? = runCatching {
        var seen: X509Certificate? = null
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) { seen = chain.firstOrNull(); throw CertificateException("lecture seule") }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), null) }
        val c = OkHttpClient.Builder().sslSocketFactory(ctx.socketFactory, tm).connectTimeout(10, TimeUnit.SECONDS).build()
        runCatching { c.newCall(Request.Builder().url(url).head().build()).execute().close() }
        seen?.let { fingerprint(it) to it.subjectX500Principal.name }
    }.getOrNull()

    /** Ce que répond un appareil du réseau local (recherche automatique du NAS). */
    class Identity(val fingerprint: String, val subject: String, val status: Int, val dav: Boolean, val realm: String?)

    /**
     * Interroge un appareil trouvé sur le Wi-Fi SANS lui envoyer d'identifiant : le certificat est accepté ici
     * uniquement pour lire son empreinte et savoir s'il parle WebDAV. Les identifiants ne partent ensuite
     * qu'avec [client] et l'empreinte approuvée par l'utilisateur.
     */
    @android.annotation.SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    fun identify(url: String, timeoutMs: Long = 2500): Identity? = runCatching {
        var seen: X509Certificate? = null
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) { seen = chain.firstOrNull() }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), null) }
        val c = OkHttpClient.Builder().sslSocketFactory(ctx.socketFactory, tm).hostnameVerifier { _, _ -> true }
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS).followRedirects(false).build()
        c.newCall(Request.Builder().url(url).header("Depth", "0").method("PROPFIND", null).build()).execute().use { r ->
            val cert = seen ?: return@runCatching null
            Identity(fingerprint(cert), cert.subjectX500Principal.name, r.code, r.header("DAV") != null,
                r.header("WWW-Authenticate")?.let { h -> Regex("realm=\"([^\"]*)\"").find(h)?.groupValues?.get(1) })
        }
    }.getOrNull()

    fun isCertError(msg: String) = listOf("CertPathValidator", "Trust anchor", "SSLHandshake", "SSLPeerUnverified", "Hostname", "autre certificat").any { msg.contains(it, true) }

    fun hostOf(url: String) = runCatching { URI(url).host }.getOrNull() ?: url
}
