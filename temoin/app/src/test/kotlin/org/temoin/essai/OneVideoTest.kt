package org.temoin.essai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.contrat.Names
import org.temoin.envoi.Receipts
import org.temoin.essai.take.Library
import org.temoin.essai.take.OneVideo
import org.temoin.essai.take.Unfinished
import org.temoin.essai.take.Video
import org.temoin.essai.take.Whereabouts
import org.temoin.media.Piece
import java.io.File
import java.time.LocalDateTime

/** Deuxième relecture de sécurité : faire d'une prise une seule vidéo, et n'en perdre aucune. */
class OneVideoTest {
    @get:Rule val tmp = TemporaryFolder()
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) = Unit
    }
    private val take = "2026-12-28_10-00-00_abcdefgh"
    private val dir by lazy { File(tmp.root, take) }
    private val rest get() = File(dir, "$take.mp4.part")
    private val note get() = File(dir, "assemblage.txt")
    private var fell = false
    private val one = OneVideo("essai", journal) { fell }

    /** Trois vrais morceaux d'une seconde, et leur liste. */
    private fun film(): List<Piece> {
        val folder = File(dir, Names.PIECES_DIR).apply { mkdirs() }
        val made = try {
            ProcessBuilder(
                "ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=160x90:rate=30", "-t", "3",
                "-c:v", "libx264", "-g", "30", "-bf", "0", "-pix_fmt", "yuv420p", "-f", "segment", "-segment_time", "1",
                "-reset_timestamps", "1", "-segment_start_number", "1", File(folder, "seg_%06d.mp4").path,
            ).inheritIO().start().waitFor() == 0
        } catch (_: java.io.IOException) {
            false
        }
        assumeTrue("ffmpeg absent", made)
        val list = Manifest.begin(dir, "essai", journal)
        val pieces = (1..3).map { Piece(File(folder, Names.piece(it)), (it - 1) * 1_000_000L, 1_000_000L) }
        pieces.forEach { list.add(it.file, it.startUs, it.durationUs) }
        list.finish()
        return pieces
    }

    /** Batterie vide pendant l'écriture : ce reste passait pour de la place prise, et la vidéo ne se finissait plus. */
    @Test fun whatAnInterruptedTryLeftIsRemoved() {
        val pieces = film()
        rest.writeBytes(ByteArray(1_000))
        assertThrows(OneVideo.NoRoom::class.java) { one.make(dir, pieces, Long.MAX_VALUE / 2) { true } }
        assertFalse("rendu même s'il n'y a pas assez de place", rest.exists())
        rest.writeBytes(ByteArray(1_000))
        assertTrue(one.make(dir, pieces, 0) { true }.exists())
        assertFalse(rest.exists())
        assertFalse(note.exists())
    }

    /** Une prise commence : la vidéo d'avant lui laisse la place et le téléphone, et se fera après. */
    @Test fun aTakeThatBeginsGoesFirst() {
        val pieces = film()
        var asked = 0
        assertThrows(OneVideo.Yielded::class.java) { one.make(dir, pieces, 0) { ++asked < 3 } }
        assertFalse("rien ne reste", rest.exists() || note.exists())
        assertTrue(one.make(dir, pieces, 0) { true }.exists())
    }

    /** Fermé par Android ou par la personne : ce n'est pas un plantage. Trois vrais plantages, eux, arrêtent tout. */
    @Test fun onlyRealCrashesCount() {
        val pieces = film()
        repeat(5) { // tué pendant l'écriture : rien n'a pu être rangé
            note.writeText("essai\t0\ten cours")
            assertTrue(one.make(dir, pieces, 0) { true }.delete())
        }
        fell = true
        note.writeText("essai\t1\ten cours")
        assertThrows(OneVideo.Yielded::class.java) { one.make(dir, pieces, 0) { false } }
        note.writeText("essai\t2\ten cours")
        assertThrows(OneVideo.TooLong::class.java) { one.make(dir, pieces, 0) { true } }
        assertEquals(Unfinished.TOO_LONG, one.why(dir, pieces, 0))
        note.writeText("autre version\t3")
        assertEquals("nouvelle version, nouvel essai", Unfinished.SOON, one.why(dir, pieces, 0))
        assertEquals(Unfinished.ROOM, one.why(dir, pieces, Long.MAX_VALUE / 2))
        assertTrue(one.make(dir, pieces, 0) { true }.exists())
    }

    private var computer: String? = "pc"
    private val library by lazy { Library(tmp.root, "essai", journal, { computer }) }

    /** Tout est arrivé, mais la vidéo n'est pas encore faite ici : la copie légère rend sa place. */
    @Test fun theLightCopyLeavesAsSoonAsItIsUseless() {
        film()
        val light = File(dir, Names.LIGHT_DIR).apply { mkdirs() }
        library.tidy(take)
        assertTrue("pas encore arrivée", light.exists())
        Receipts(dir, "pc", journal).add(Receipts.WHOLE)
        library.tidy(take)
        assertFalse(light.exists())
        assertTrue("les morceaux, eux, attendent la vidéo", File(dir, Names.PIECES_DIR).exists())
        library.recover { null }
        assertTrue(File(dir, "$take.mp4").exists())
        assertFalse(File(dir, Names.PIECES_DIR).exists())
    }

    /** Ordinateur remplacé, puis « Renvoyer » : elle attend le nouveau, et Témoin fermé continue de l'envoyer. */
    @Test fun sentAgainToANewComputerItIsWaited() {
        dir.mkdirs()
        File(dir, "$take.mp4").writeBytes(ByteArray(10))
        Receipts(dir, "vieux", journal).add(Receipts.WHOLE)
        computer = "neuf"
        assertEquals(Whereabouts.PHONE_ONLY, library.where(take))
        assertFalse(library.waiting())
        File(dir, "a-renvoyer").createNewFile()
        assertEquals(Whereabouts.WAITING, library.where(take))
        assertTrue(library.waiting())
    }

    /** Montrée en copie légère, puis perdue par l'ordinateur pendant l'empreinte : elle n'est pas supprimée. */
    @Test fun whatTheComputerJustLostIsKept() {
        film()
        val receipts = Receipts(dir, "pc", journal).apply { add(Receipts.LIGHT) }
        val shown = Video(take, LocalDateTime.now(), File("x"), 0, library.where(take))
        assertEquals(Whereabouts.LIGHT, shown.where)
        assertTrue(library.stillAs(shown))
        receipts.forget()
        assertFalse(library.stillAs(shown))
        assertTrue("choisie alors qu'elle attendait", library.stillAs(shown.copy(where = Whereabouts.WAITING)))
    }

    /** Ordinateur relié mais éteint : quelques secondes de film se terminent toujours ; une longue prise attend. */
    @Test fun aShortVideoNeedsLittleRoom() {
        val mb = 1024L * 1024
        assertTrue(Library.toFilm(35 * mb) < 400 * mb)
        assertEquals(1024 * mb, Library.toFilm(2_000 * mb))
    }

    /** Pendant l'assemblage, ce qui est déjà écrit n'est pas de la place à libérer. */
    @Test fun whatIsBeingWrittenIsNotMissingRoom() {
        val pieces = film()
        val writing = File(dir, "$take.mp4.part").apply { writeBytes(ByteArray(80_000_000)) }
        val keep = dir.usableSpace + 40_000_000
        assertEquals(Unfinished.SOON, one.why(dir, pieces, keep))
        writing.delete()
        assertEquals(Unfinished.ROOM, one.why(dir, pieces, keep + 80_000_000))
    }

    /** Téléphone éteint pendant le rangement qui suit la vidéo : il se finit à l'ouverture, rien ne part à moitié. */
    @Test fun tidyingCutByAPowerLossIsFinished() {
        library.finish(take, film())
        library.recover { null }
        assertTrue("un ordinateur relié attend ses morceaux", File(dir, Names.PIECES_DIR).exists())
        computer = null
        library.recover { null }
        assertTrue("retiré : ils attendent le suivant", File(dir, Names.PIECES_DIR).exists())
        File(dir, "filmee-sans-ordinateur").createNewFile() // éteint juste après la vidéo
        File(dir, "morceaux-supprimes").mkdirs() // éteint au milieu d'une suppression
        library.recover { null }
        assertEquals(setOf("manifest.json", "$take.mp4"), dir.list()!!.toSet())
    }

    /**
     * Pas encore terminée, faute de place, quand l'ordinateur est retiré : elle perdait ses morceaux avant qu'il ne
     * soit relié, et ne partait plus jamais. Filmée sans ordinateur, elle n'attend personne.
     */
    @Test fun anUnfinishedTakeStillWaitsForTheComputer() {
        for (alone in listOf(false, true)) {
            dir.deleteRecursively()
            computer = if (alone) null else "pc"
            library.create(take, light = false)
            film()
            computer = null
            library.recover { null }
            assertTrue("la vidéo est faite", File(dir, "$take.mp4").exists())
            computer = "pc"
            library.recover { null }
            assertEquals("filmée sans ordinateur : $alone", !alone, library.waiting())
        }
    }

    /** Filmée sans ordinateur, puis un ordinateur est relié avant que la vidéo ne soit faite : elle part. */
    @Test fun aComputerLinkedInTimeReceivesTheTake() {
        computer = null
        library.create(take, light = false)
        film()
        computer = "pc"
        library.recover { null }
        assertEquals(Whereabouts.WAITING, library.where(take))
    }
}
