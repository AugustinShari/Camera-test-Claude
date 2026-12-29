package org.temoin.essai

import org.junit.Assert.assertEquals
import org.junit.Test
import org.temoin.essai.first.Page

/** L'ordre des quatre pages : sans ordinateur relié, pas de vidéo d'essai. */
class FirstPagesTest {
    private fun way(linked: Boolean) = generateSequence(Page.PERMISSIONS) { it.next(linked) }.toList()

    @Test fun forwards() {
        assertEquals(Page.entries.toList(), way(linked = true))
        assertEquals(Page.entries - Page.TRIAL, way(linked = false))
    }

    @Test fun backwards() = listOf(true, false).forEach { linked ->
        assertEquals(way(linked), generateSequence(Page.QUICK) { it.before(linked) }.toList().reversed())
    }
}
