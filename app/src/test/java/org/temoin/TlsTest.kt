package org.temoin

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** Serveur HTTPS au certificat auto-signé, comme un NAS Synology par défaut. */
class TlsTest {
    private fun server(): Pair<MockWebServer, HeldCertificate> {
        val cert = HeldCertificate.Builder().commonName("synology").build() // ne mentionne pas l'adresse IP
        val srv = MockWebServer()
        srv.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        repeat(5) { srv.enqueue(MockResponse().setResponseCode(201)) }
        srv.start(InetAddress.getByName("127.0.0.1"), 0)
        return srv to cert
    }

    private fun call(pin: String, url: String) = runCatching {
        Tls.client(pin).newCall(Request.Builder().url(url).get().build()).execute().use { it.code }
    }

    @Test fun refusedWithoutPinAcceptedWithRightPinRefusedWithWrongPin() {
        val (srv, cert) = server()
        val url = "https://127.0.0.1:${srv.port}/Videos/"
        val noPin = call("", url)
        assertTrue(noPin.isFailure && Tls.isCertError(noPin.exceptionOrNull().toString()))

        val probe = Tls.probe(url)
        assertNotNull(probe)
        assertEquals(Tls.fingerprint(cert.certificate), probe!!.first)

        assertEquals(201, call(probe.first, url).getOrThrow())

        val wrong = Tls.fingerprint(HeldCertificate.Builder().build().certificate)
        assertTrue(call(wrong, url).isFailure)
        srv.shutdown()
    }

    /** Certificat approuvé : même un certificat reconnu par Android est refusé à sa place, sans consulter les autorités du téléphone. */
    @Test fun anApprovedCertificateIsTheOnlyOneAccepted() {
        val mine = HeldCertificate.Builder().build().certificate; val other = HeldCertificate.Builder().build().certificate
        val tm = Tls.client(Tls.fingerprint(mine)).x509TrustManager!!
        tm.checkServerTrusted(arrayOf(mine), "ECDHE_ECDSA")
        val e = runCatching { tm.checkServerTrusted(arrayOf(other), "ECDHE_ECDSA") }.exceptionOrNull()!!
        assertEquals("autre certificat que celui approuvé", e.message); assertTrue(Tls.isCertError(e.message!!))
    }
}

class WebDavDiagnoseTest {
    @Test fun missingFolderListsAvailableShares() {
        val srv = MockWebServer()
        srv.enqueue(MockResponse().setResponseCode(404))
        srv.enqueue(MockResponse().setResponseCode(207).setBody(
            """<?xml version="1.0"?><D:multistatus xmlns:D="DAV:"><D:response><D:href>/</D:href></D:response>""" +
            """<D:response><D:href>/Public/</D:href></D:response><D:response><D:href>/Videos%20NAS/</D:href></D:response></D:multistatus>"""))
        srv.start()
        val msg = WebDavClient(srv.url("/public").toString().trimEnd('/'), "guest", "x").test()
        assertTrue(msg, msg.contains("Public") && msg.contains("Videos NAS") && msg.contains("404"))
        srv.shutdown()
    }
}
