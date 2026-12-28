package org.temoin.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.temoin.contrat.Journal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class BoundedTest {
    private val notes = ArrayList<String>()
    private val journal = object : Journal {
        override fun note(topic: String, text: String, error: Throwable?) { notes += text }
    }

    @Test fun `un encodeur ne se ferme jamais pendant que sa derniere image s'ecrit`() {
        val written = CountDownLatch(1)
        val writer = thread { written.await() }
        val closed = CountDownLatch(1)
        val early = AtomicBoolean()
        val before = System.nanoTime()
        afterEnd(writer, journal, "l'encodeur", ms = 50) {
            early.set(writer.isAlive)
            closed.countDown()
        }
        assertTrue("n'attend pas sans limite", System.nanoTime() - before < 2_000_000_000)
        assertEquals("pas encore fermé", 1, closed.count)
        assertEquals("dit au journal", 1, notes.size)
        written.countDown()
        assertTrue("fermé ensuite", closed.await(5, TimeUnit.SECONDS))
        assertFalse("jamais avant la fin", early.get())
    }

    @Test fun `deja fini, il se ferme aussitot`() {
        var closed = false
        afterEnd(thread { }, journal, "l'encodeur") { closed = true }
        assertTrue(closed)
        assertTrue(notes.isEmpty())
    }

    /** Relecture du 28/12/2026 : un micro qui ne répond pas au départ bloquait toute la prise. */
    @Test fun `un micro qui ne s'ouvre pas ne retient personne, et se referme s'il arrive trop tard`() {
        val answered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val before = System.nanoTime()
        val mic = opened(journal, "micro", 50, { _: String -> closed.countDown() }) {
            answered.await()
            "micro"
        }
        assertEquals(null, mic)
        assertTrue(System.nanoTime() - before < 2_000_000_000)
        assertEquals("pas encore ouvert", 1, closed.count)
        answered.countDown()
        assertTrue("arrivé trop tard : rendu", closed.await(5, TimeUnit.SECONDS))
        assertEquals("ouvert à temps", "micro", opened(journal, "micro", 5_000, { _: String -> }) { "micro" })
        assertEquals("refusé", null, opened(journal, "micro", 5_000, { _: String -> }) { error("pris") })
    }

    /** Deuxième relecture : préparer le son interrogeait déjà le service du son, hors de toute limite de temps. */
    @Test fun `preparer le son ne demande rien a Android`() {
        Sound(emptyList(), journal) {} // ici, tout appel à Android lève une erreur
    }

    /** En appel, la première vidéo disait « le son s'est coupé », la deuxième ne disait plus rien. */
    @Test fun `chaque prise dit elle-meme que le son manque`() {
        repeat(2) {
            val s = Silence()
            assertEquals("pas encore d'image", null, s.news(filmed = false, silent = true))
            assertEquals(true, s.news(filmed = true, silent = true))
            assertEquals("dit une fois", null, s.news(filmed = true, silent = true))
            assertEquals(false, s.news(filmed = true, silent = false))
        }
    }
}
