package org.temoin.essai

import org.junit.Assert.assertEquals
import org.junit.Test
import org.temoin.essai.quick.Opening

/** S5 : aucune autre application ne peut lancer une prise. */
class OpeningTest {
    @Test fun anotherApplicationCannotFilm() {
        assertEquals(Opening.READY, Opening.of(byIcon = true, film = false, bySystem = false))
        val pretends = Opening.of(byIcon = true, film = true, bySystem = false)
        assertEquals("même en imitant la tuile", Opening.READY, pretends)
    }

    @Test fun theKeyFilms() = assertEquals(Opening.FILM, Opening.of(byIcon = true, film = false, bySystem = true))

    @Test fun theTileFilmsAndTheNotificationOnlyShows() {
        assertEquals(Opening.FILM, Opening.of(byIcon = false, film = true, bySystem = false))
        assertEquals(Opening.SHOW, Opening.of(byIcon = false, film = false, bySystem = false))
    }
}
