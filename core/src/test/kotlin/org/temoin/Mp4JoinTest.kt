package org.temoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.math.abs

/** Assemblage vérifié avec ffmpeg/ffprobe (s'ils sont installés) : chaque image et chaque son doivent être identiques à l'original. */
class Mp4JoinTest {
    companion object {
        private lateinit var dir: File
        private var ready = false
        private fun sh(vararg c: String): String {
            val p = ProcessBuilder(*c).redirectErrorStream(true).start()
            val o = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { c.joinToString(" ") + "\n" + o.takeLast(1500) }
            return o
        }

        @BeforeClass @JvmStatic fun media() {
            if (runCatching { sh("ffmpeg", "-version"); sh("ffprobe", "-version") }.isFailure) return
            dir = createTempDirectory("mp4join").toFile()
            // Comme un téléphone (aucune image B) en H.264 et HEVC, plus un cas avec images B.
            for ((name, enc, tag) in listOf(Triple("h264", "libx264", "avc1"), Triple("hevc", "libx265", "hvc1"), Triple("h264b", "libx264", "avc1"))) {
                val src = File(dir, "$name.mp4").path
                // Image de test animée + son continu : la moindre erreur d'assemblage change les empreintes image par image.
                sh("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=30:duration=20", "-f", "lavfi", "-i", "sine=frequency=440:beep_factor=4:sample_rate=48000:duration=20",
                    "-c:v", enc, "-preset", if (name == "h264b") "veryfast" else "ultrafast", "-g", "30", "-keyint_min", "30", "-sc_threshold", "0", "-flags", "+cgop", "-bf", if (name == "h264b") "2" else "0",
                    "-x265-params", "keyint=30:min-keyint=30:scenecut=0:bframes=0:open-gop=0:log-level=error", "-c:a", "aac", "-b:a", "96k", "-tag:v", tag, src)
                File(dir, name).mkdirs()
                sh("ffmpeg", "-y", "-loglevel", "error", "-i", src, "-c", "copy", "-f", "segment", "-segment_time", "5", "-reset_timestamps", "1", "-segment_format", "mp4", File(dir, "$name/seg_%06d.mp4").path)
            }
            ready = true
        }
    }

    private fun segs(name: String) = File(dir, name).listFiles()!!.sortedBy { it.name }
    /** Position réelle de chaque morceau (comme le manifeste) : temps de la première image. */
    private fun starts(name: String): List<Long> { var t = 0L; return segs(name).map { f -> t.also { t += frames(f, "v").size * 1_000_000L / 30 } } }
    /** Empreinte de chaque image (ou son) décodé. */
    private fun frames(f: File, stream: String) = sh("ffmpeg", "-loglevel", "error", "-i", f.path, "-map", "0:$stream:0", "-f", "framemd5", "-").lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.substringAfterLast(',').trim() }
    /** Empreinte des paquets (son ou image) tels qu'ils sont stockés, sans décodage. */
    private fun packets(f: File, stream: String) = sh("ffmpeg", "-loglevel", "error", "-i", f.path, "-map", "0:$stream:0", "-c", "copy", "-f", "framemd5", "-").lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.substringAfterLast(',').trim() }
    private fun pts(f: File, stream: String) = sh("ffprobe", "-v", "error", "-select_streams", "$stream:0", "-show_entries", "packet=pts_time", "-of", "csv=p=0", f.path)
        .lines().mapNotNull { it.trim().trimEnd(',').toDoubleOrNull() }.sorted()
    private fun decodeErrors(f: File) = ProcessBuilder("ffmpeg", "-loglevel", "error", "-i", f.path, "-f", "null", "-").redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()

    private fun checkIdentical(name: String, starts: Boolean) {
        val out = File(dir, "assemble-$name-$starts.mp4")
        val at = starts(name)
        val r = Mp4Join.join(segs(name).mapIndexed { i, f -> Mp4Join.Piece(f, if (starts) at[i] else null) }, out)
        assertEquals("un seul fichier", 1, r.size); assertEquals(0, r[0].gaps)
        assertEquals("", decodeErrors(out))
        assertEquals("images identiques", frames(File(dir, "$name.mp4"), "v"), frames(out, "v"))
        assertEquals("durée", 20.0, r[0].durationMs / 1000.0, 0.1)
        // Son : mêmes trames, dans l'ordre, sans trou (chaque trame dure 1024/48000 s).
        val a = pts(out, "a")
        a.zipWithNext { x, y -> assertEquals("son continu", 1024 / 48000.0, y - x, 0.002) }
        val src = File(dir, "$name.mp4")
        // (le 1er paquet porte une étiquette d'amorçage ajoutée par ffmpeg, qui change son empreinte)
        if (name == "h264b") assertEquals(segs(name).sumOf { packets(it, "a").size }, packets(out, "a").size) // étiquettes ffmpeg différentes à chaque morceau
        else assertEquals("son identique, paquet par paquet", segs(name).flatMap { packets(it, "a") }.drop(1), packets(out, "a").drop(1))
        // Synchronisation son/image : écart entre la 1re image et le dernier son, puis la dernière image, comme dans l'original.
        assertEquals(pts(src, "a").last() - pts(src, "v").first(), a.last() - pts(out, "v").first(), 0.002)
        assertEquals(pts(src, "v").last() - pts(src, "v").first(), pts(out, "v").last() - pts(out, "v").first(), 0.002)
    }

    @Test fun h264FramesAreIdenticalToOriginal() { assumeTrue(ready); checkIdentical("h264", true); checkIdentical("h264", false) }
    @Test fun hevcFramesAreIdenticalToOriginal() { assumeTrue(ready); checkIdentical("hevc", true); checkIdentical("hevc", false) }
    @Test fun bFramesAreSupportedToo() { assumeTrue(ready); checkIdentical("h264b", true) }

    @Test fun missingPieceIsSkippedAndReported() {
        assumeTrue(ready)
        val s = segs("h264"); val at = starts("h264"); val out = File(dir, "trou.mp4")
        val missing = frames(s[2], "v").size
        val r = Mp4Join.join(listOf(0, 1, 3).map { Mp4Join.Piece(s[it], at[it]) }, out)
        assertEquals(1, r.size); assertEquals(1, r[0].gaps); assertEquals((600 - missing) / 30.0, r[0].durationMs / 1000.0, 0.1)
        assertEquals("", decodeErrors(out))
        assertEquals(600 - missing, frames(out, "v").size)
    }

    @Test fun pieceWithoutSoundKeepsPictureAndSync() {
        assumeTrue(ready)
        val s = segs("h264"); val mute = File(dir, "muet.mp4")
        sh("ffmpeg", "-y", "-loglevel", "error", "-i", s[1].path, "-an", "-c", "copy", mute.path)
        val out = File(dir, "avec-muet.mp4"); val at = starts("h264")
        val r = Mp4Join.join(listOf(s[0], mute, s[2], s[3]).mapIndexed { i, f -> Mp4Join.Piece(f, at[i]) }, out)
        assertEquals(1, r.size); assertEquals(600, frames(out, "v").size)
        val src = File(dir, "h264.mp4")
        assertEquals(pts(src, "a").last() - pts(src, "v").first(), pts(out, "a").last() - pts(out, "v").first(), 0.002) // le son revient au bon moment
    }

    @Test fun differentRotationStartsNewFile() {
        assumeTrue(ready)
        val s = segs("h264"); val rot = File(dir, "tourne.mp4")
        sh("ffmpeg", "-y", "-loglevel", "error", "-display_rotation", "180", "-i", s[1].path, "-c", "copy", rot.path)
        val r = Mp4Join.join(listOf(Mp4Join.Piece(s[0]), Mp4Join.Piece(rot), Mp4Join.Piece(rot)), File(dir, "rot.mp4"))
        assertEquals(listOf("rot.mp4", "rot - partie 2.mp4"), r.map { it.file.name })
        assertEquals(frames(rot, "v").size * 2 / 30.0, r[1].durationMs / 1000.0, 0.1)
    }

    @Test fun damagedPiecesAreRejectedCleanly() {
        assumeTrue(ready)
        val ok = segs("h264")[0]
        val cut = File(dir, "coupe.mp4").apply { writeBytes(ok.readBytes().copyOf((ok.length() * 0.7).toInt())) }
        val junk = File(dir, "bruit.mp4").apply { writeBytes(ByteArray(5000) { (it * 31).toByte() }) }
        for (bad in listOf(cut, junk)) assertThrows(IOException::class.java) { Mp4Join.join(listOf(Mp4Join.Piece(ok), Mp4Join.Piece(bad)), File(dir, "x.mp4")) }
        assertTrue(!File(dir, "x.mp4").exists() && !File(dir, "x.mp4.part").exists())
    }

    @Test fun probeReadsCharacteristics() {
        assumeTrue(ready)
        val i = Mp4Join.probe(segs("hevc")[0])
        val n = frames(segs("hevc")[0], "v").size
        assertEquals(320, i.width); assertEquals(180, i.height); assertEquals(n, i.videoSamples); assertTrue(abs(i.durationMs - n * 1000L / 30) < 60)
    }
}
