package org.temoin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

/** Vérifie l'interopérabilité avec l'outil officiel « age » (s'il est installé). */
class AgeTest {
    private fun ageCli() = runCatching { ProcessBuilder("age", "--version").start().waitFor() == 0 }.getOrDefault(false)

    @Test fun roundTripAllSizes() {
        val id = Age.generate()
        for (size in listOf(0, 1, 65535, 65536, 65537, 131072, 300_000)) {
            val data = Random(size).nextBytes(size)
            val enc = ByteArrayOutputStream().also { Age.encrypt(ByteArrayInputStream(data), it, listOf(id.publicKey)) }.toByteArray()
            val dec = ByteArrayOutputStream().also { Age.decrypt(ByteArrayInputStream(enc), it, id) }.toByteArray()
            assertArrayEquals("taille $size", data, dec)
        }
    }

    @Test fun keysRoundTrip() {
        val id = Age.generate()
        assertArrayEquals(id.secret, Age.parseIdentity(id.toString()).secret)
        assertArrayEquals(id.publicKey, Age.parseRecipient(id.recipient))
    }

    @Test fun officialCliDecryptsOurFiles() {
        assumeTrue(ageCli())
        val dir = createTempDir()
        val id = Age.generate()
        val key = File(dir, "key.txt").apply { writeText("# public key: ${id.recipient}\n$id\n") }
        for (size in listOf(0, 5, 65536, 200_001)) {
            val plain = File(dir, "p$size").apply { writeBytes(Random(size).nextBytes(size)) }
            val enc = File(dir, "p$size.age")
            Age.encryptFile(plain, enc, listOf(id.publicKey, Age.generate().publicKey))
            val out = File(dir, "o$size")
            val p = ProcessBuilder("age", "-d", "-i", key.path, "-o", out.path, enc.path).redirectErrorStream(true).start()
            val log = p.inputStream.bufferedReader().readText()
            assertEquals("age -d a échoué : $log", 0, p.waitFor())
            assertArrayEquals(plain.readBytes(), if (out.exists()) out.readBytes() else ByteArray(0))
        }
    }

    @Test fun weDecryptOfficialCliFiles() {
        assumeTrue(ageCli())
        val dir = createTempDir()
        val id = Age.generate()
        val plain = File(dir, "p").apply { writeBytes(Random(7).nextBytes(150_000)) }
        val enc = File(dir, "p.age")
        assertEquals(0, ProcessBuilder("age", "-r", id.recipient, "-o", enc.path, plain.path).start().waitFor())
        val dec = ByteArrayOutputStream().also { o -> enc.inputStream().use { Age.decrypt(it, o, id) } }.toByteArray()
        assertArrayEquals(plain.readBytes(), dec)
    }

    @Test fun cliKeyAccepted() {
        assumeTrue(ageCli())
        val out = ProcessBuilder("age-keygen").start().inputStream.bufferedReader().readText()
        val secret = out.lines().first { it.startsWith("AGE-SECRET-KEY-") }
        val pub = out.lines().first { it.startsWith("# public key: ") }.removePrefix("# public key: ")
        assertEquals(pub, Age.parseIdentity(secret).recipient)
    }
}
