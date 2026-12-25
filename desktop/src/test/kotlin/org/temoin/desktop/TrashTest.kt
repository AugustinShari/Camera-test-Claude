package org.temoin.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import kotlin.io.path.createTempDirectory

/** La vraie corbeille de Windows (lancé sur un vrai Windows, voir compilation.yml). */
class TrashTest {
    private val box = createTempDirectory("corbeille").toFile()
    @Before fun onWindowsOnly() = assumeTrue(System.getProperty("os.name").startsWith("Windows"))

    /** Fichiers de la corbeille, tous disques confondus. */
    private fun bin() = File.listRoots().flatMap { r -> File(r, "\$Recycle.Bin").walkTopDown().onFail { _, _ -> }.filter { it.isFile }.map { it.length() }.toList() }

    @Test fun aVideoAndAFolderGoToTheBin() {
        val video = File(box, "2026-12-25_10-00-00_abcdefgh.mp4").apply { writeBytes(ByteArray(123_457)) }
        val dir = File(box, "2026-12-25_10-00-00_abcdefgh/morceaux").apply { mkdirs() }.parentFile
        File(dir, "morceaux/seg_000001.mp4").writeBytes(ByteArray(98_765))
        assertTrue("vidéo acceptée", toTrash(video)); assertFalse(video.exists())
        assertTrue("dossier accepté", toTrash(dir)); assertFalse(dir.exists())
        val there = bin()
        assertTrue("la vidéo est récupérable", 123_457L in there)
        assertTrue("les morceaux aussi", 98_765L in there)
    }

    /** Ouverte dans un lecteur : refusée, et toujours là. */
    @Test fun anOpenVideoStays() {
        val video = File(box, "ouverte.mp4").apply { writeBytes(ByteArray(1000)) }
        RandomAccessFile(video, "r").use {
            it.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, 1000)
            assertFalse(toTrash(video) && !video.exists())
        }
        assertTrue(video.exists())
    }
}
