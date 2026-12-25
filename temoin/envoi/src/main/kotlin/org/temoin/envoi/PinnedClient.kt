package org.temoin.envoi

import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** Règle une connexion auprès du système pour qu'un silence de `deadMs` la déclare morte. Propre à Android. */
fun interface SocketTuner { fun tune(socket: Socket, deadMs: Int) }

/**
 * Connexion à un seul ordinateur, reconnu à l'empreinte de son certificat lue dans le code QR. Tout autre est refusé
 * avant que quoi que ce soit ne lui soit envoyé.
 */
internal object PinnedClient {
    /** Sans aucun signe de vie pendant ce temps, l'envoi repart sur une connexion neuve ; Android attendrait 30 s. */
    private const val DEAD_MS = 7_000

    /** Un appareil qui accepte la connexion puis se tait ne retient pas l'envoi plus longtemps. */
    private const val HANDSHAKE_MS = 5_000

    fun build(fingerprint: String, tuner: SocketTuner): OkHttpClient {
        val trust = OnlyThisOne(fingerprint)
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        return OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY) // son propre ordinateur : jamais par l'intermédiaire annoncé par un Wi-Fi inconnu
            .socketFactory(Watched(tuner))
            .sslSocketFactory(Hurried(tls.socketFactory), trust)
            // Le certificat ne porte pas l'adresse de l'ordinateur : c'est son empreinte qui le désigne.
            .hostnameVerifier { _, session ->
                (session.peerCertificates.firstOrNull() as? X509Certificate)?.let(trust::isIt) == true
            }
            .connectTimeout(4, TimeUnit.SECONDS).writeTimeout(45, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
            // Un envoi redirigé deviendrait une simple lecture, dont la réponse passerait pour une vidéo bien reçue.
            .followRedirects(false).followSslRedirects(false)
            .build()
    }

    private class OnlyThisOne(private val fingerprint: String) : X509TrustManager {
        fun isIt(c: X509Certificate) = MessageDigest.getInstance("SHA-256").digest(c.encoded)
            .joinToString(":") { "%02X".format(java.util.Locale.ROOT, it) }.equals(fingerprint, ignoreCase = true)

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            if (chain.isEmpty() || !isIt(chain[0])) throw CertificateException("autre ordinateur que celui relié")
        }

        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private class Watched(private val tuner: SocketTuner) : SocketFactory() {
        override fun createSocket() = Socket().also { tuner.tune(it, DEAD_MS) }
        override fun createSocket(host: String, port: Int): Socket = to(InetSocketAddress(host, port))
        override fun createSocket(host: InetAddress, port: Int): Socket = to(InetSocketAddress(host, port))
        override fun createSocket(host: String, port: Int, from: InetAddress, fromPort: Int): Socket =
            to(InetSocketAddress(host, port), InetSocketAddress(from, fromPort))
        override fun createSocket(host: InetAddress, port: Int, from: InetAddress, fromPort: Int): Socket =
            to(InetSocketAddress(host, port), InetSocketAddress(from, fromPort))

        private fun to(there: InetSocketAddress, from: InetSocketAddress? = null) = createSocket().apply {
            from?.let(::bind)
            connect(there)
        }
    }

    /** Présentation des certificats en [HANDSHAKE_MS] au plus ; OkHttp remet ensuite l'attente normale. */
    private class Hurried(private val real: SSLSocketFactory) : SSLSocketFactory() {
        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
            s.soTimeout = HANDSHAKE_MS
            return real.createSocket(s, host, port, autoClose)
        }

        override fun getDefaultCipherSuites(): Array<String> = real.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = real.supportedCipherSuites
        override fun createSocket(host: String, port: Int): Socket = real.createSocket(host, port)
        override fun createSocket(host: InetAddress, port: Int): Socket = real.createSocket(host, port)
        override fun createSocket(host: String, port: Int, from: InetAddress, fromPort: Int): Socket =
            real.createSocket(host, port, from, fromPort)
        override fun createSocket(host: InetAddress, port: Int, from: InetAddress, fromPort: Int): Socket =
            real.createSocket(host, port, from, fromPort)
    }
}
