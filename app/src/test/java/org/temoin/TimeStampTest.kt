package org.temoin

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TSPAlgorithms
import org.bouncycastle.tsp.TimeStampRequest
import org.bouncycastle.tsp.TimeStampResponseGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Date

class TimeStampTest {
    @Test fun requestEncodesSha256OfManifest() {
        val h = MessageDigest.getInstance("SHA-256").digest("manifeste".toByteArray())
        val parsed = TimeStampRequest(TimeStamp.request(h).encoded)
        assertArrayEquals(h, parsed.messageImprintDigest)
    }

    /** Autorité d'essai ; [forger] : elle montre son certificat, mais signe avec une autre clé. */
    private fun authority(kind: String, forger: Boolean = false): (ByteArray) -> ByteArray {
        val alg = if (kind == "RSA") "SHA512withRSA" else "SHA256withECDSA"
        val gen = KeyPairGenerator.getInstance(kind).apply { initialize(if (kind == "RSA") 2048 else 256) }; val kp = gen.generateKeyPair(); val signer = if (forger) gen.generateKeyPair() else kp
        val now = System.currentTimeMillis(); val name = X500Name("CN=Horodatage d'essai")
        val cert = JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date(now - 3_600_000), Date(now + 3_600_000), name, kp.public)
            .addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping)).build(JcaContentSignerBuilder(alg).build(kp.private))
        val tokens = TimeStampTokenGenerator(JcaSimpleSignerInfoGeneratorBuilder().build(alg, signer.private, JcaX509CertificateConverter().getCertificate(cert)),
            JcaDigestCalculatorProviderBuilder().build().get(AlgorithmIdentifier(TSPAlgorithms.SHA256)), ASN1ObjectIdentifier("1.2.3.4")).apply { addCertificates(JcaCertStore(listOf(cert))) }
        return { TimeStampResponseGenerator(tokens, TSPAlgorithms.ALLOWED).generate(TimeStampRequest(it), BigInteger.ONE, Date()).encoded }
    }

    private fun ask(answer: (ByteArray) -> Buffer): Pair<File, Result<File>> {
        val m = File(createTempDir(), "manifest.json").apply { writeText("{}") }
        val r = MockWebServer().use { s ->
            s.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setBody(answer(request.body.readByteArray())) }
            runCatching { TimeStamp.stampFile(s.url("/").toString(), m) }
        }
        return m to r
    }

    /** Un horodatage gardé n'est jamais redemandé : s'il était faux, il rendrait suspecte une prise authentique, pour toujours. */
    @Test fun onlyAGenuineTimestampIsKept() {
        for (kind in listOf("RSA", "EC")) {
            val (m, ok) = ask { q -> Buffer().write(authority(kind)(q)) }; assertTrue("$kind : ${ok.exceptionOrNull()}", ok.isSuccess); assertTrue(File(m.parentFile, "manifest.tsr").length() > 0)
            val (n, bad) = ask { q -> Buffer().write(authority(kind, forger = true)(q)) }; assertTrue("${bad.exceptionOrNull()}", "signature fausse" in "${bad.exceptionOrNull()}")
            assertFalse(File(n.parentFile, "manifest.tsr").exists())
        }
    }

    /** Réponse démesurée : arrêtée avant de remplir la mémoire, ce qui fermerait l'app en pleine prise. */
    @Test fun aHugeAnswerIsRefused() {
        val (m, r) = ask { Buffer().write(ByteArray(3_000_000)) }
        assertTrue("${r.exceptionOrNull()}", "trop longue" in "${r.exceptionOrNull()}"); assertEquals(listOf("manifest.json"), m.parentFile!!.list()!!.toList())
    }
}
