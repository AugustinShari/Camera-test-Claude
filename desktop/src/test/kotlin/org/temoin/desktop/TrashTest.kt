package org.temoin.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import kotlin.io.path.createTempDirectory

/** Ce que seul un vrai Windows peut dire : sa corbeille, ses noms courts (voir compilation.yml). */
class TrashTest {
    private val box = createTempDirectory("corbeille").toFile()
    @Before fun onWindowsOnly() = assumeTrue(System.getProperty("os.name").startsWith("Windows"))

    /** Fichiers de la corbeille, tous disques confondus. */
    private fun bin() = File.listRoots().flatMap { r -> File(r, "\$Recycle.Bin").walkTopDown().onFail { _, _ -> }.filter { it.isFile }.map { it.length() }.toList() }

    @Test fun aVideoAndAFolderGoToTheBin() {
        val video = File(box, "2026-12-25_10-00-00_abcdefgh.mp4").apply { writeBytes(ByteArray(123_457)) }
        val dir = File(box, "2026-12-25_10-00-00_abcdefgh/morceaux").apply { mkdirs() }.parentFile
        File(dir, "morceaux/seg_000001.mp4").writeBytes(ByteArray(98_765))
        val t = Trash({ box }); val bin = t.binKeeps(listOf(video, dir)); println("corbeille jugée sûre : $bin")
        assertTrue("vidéo acceptée", t.take(video, bin = true)); assertFalse(video.exists())
        assertTrue("dossier accepté", t.take(dir, bin = true)); assertFalse(dir.exists())
        val there = bin()
        assertTrue("la vidéo est récupérable", 123_457L in there)
        assertTrue("les morceaux aussi", 98_765L in there)
    }

    /** Ouverte dans un lecteur : refusée, et toujours là. */
    @Test fun anOpenVideoStays() {
        val video = File(box, "ouverte.mp4").apply { writeBytes(ByteArray(1000)) }
        RandomAccessFile(video, "r").use {
            it.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, 1000)
            for (bin in listOf(true, false)) assertFalse(Trash({ box }).take(video, bin) && !video.exists())
        }
        assertTrue(video.exists())
    }

    /** Disque sans corbeille, imité par une lettre donnée à un dossier : la vidéo va dans « Supprimees », jamais au néant. */
    @Test fun aDiskWithoutABinKeepsEverything() {
        assertEquals(0, ProcessBuilder("cmd", "/c", "subst", "T:", box.path).start().waitFor())
        try {
            val video = File("T:\\Videos\\a.mp4").apply { parentFile.mkdirs(); writeBytes(ByteArray(5_000)) }; val t = Trash({ File("T:\\") })
            assertFalse("aucune corbeille ici", t.binKeeps(listOf(video))); assertTrue(t.take(video, bin = false)); assertFalse(video.exists()); assertEquals(5_000L, File(box, "Supprimees/a.mp4").length())
        } finally { ProcessBuilder("cmd", "/c", "subst", "T:", "/d").start().waitFor() }
    }

    /** Windows fabrique un nom court pour chaque dossier (« 2026-1~1 ») : il ne doit pas ouvrir la prise d'un autre téléphone. */
    @Test fun aShortNameIsRefused() {
        val take = "2026-12-25_10-00-00_abcdefgh"; val r = Receiver(File(box, "reglages")) {}; r.folder = box; File(box, "Temoin/$take/morceaux").mkdirs()
        val short = ProcessBuilder("cmd", "/c", "for %I in (\"${File(box, "Temoin/$take").path}\") do @echo %~snxI").start().inputStream.bufferedReader().readText().trim()
        println("nom court donné par Windows : $short"); assertTrue(r.resolve("/Temoin/$take/morceaux/seg_000001.mp4") != null)
        assumeTrue("ce disque n'en fabrique pas", '~' in short); assertTrue(r.resolve("/Temoin/$short/morceaux/seg_000001.mp4") == null)
        assertTrue("majuscules", r.resolve("/temoin/$take/") == null)
    }
}
