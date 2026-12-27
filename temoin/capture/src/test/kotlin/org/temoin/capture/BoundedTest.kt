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
}
