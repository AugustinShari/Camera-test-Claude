package org.temoin

import org.junit.Assert.assertEquals
import org.junit.Test

/** Valeur de référence calculée avec botocore (implémentation officielle d'AWS en Python). */
class S3SignTest {
    @Test fun matchesBotocore() {
        val body = "Temoin segment test".toByteArray()
        val hash = S3Client.sha256Hex(body)
        assertEquals("296740c55fb863057e238cef5533e332a74eb742659a2bf95eccdf49c4a15a15", hash)
        val auth = S3Client.authorization("PUT", "minio.example.org:9000",
            "/preuves/Temoin/2026-12-21_10-00-00/seg_000001.mp4.age", hash, "20261221T194801Z",
            "eu-west-1", "AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY")
        assertEquals("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20261221/eu-west-1/s3/aws4_request, " +
            "SignedHeaders=host;x-amz-content-sha256;x-amz-date, " +
            "Signature=6e8cab8b04a7df17a628c8c2f4f3fdf07bb1549a3c50d09731dae72ee68e7644", auth)
    }

    @Test fun encodesPathSegments() {
        assertEquals("seg_000001.mp4.age", S3Client.encode("seg_000001.mp4.age"))
        assertEquals("a%20b%C3%A9", S3Client.encode("a bé"))
    }
}
