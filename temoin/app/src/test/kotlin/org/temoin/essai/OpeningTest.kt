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

    /** Relecture du 28/12/2026 : avant ce correctif, une application pouvait se faire passer pour Android. */
    @Test fun oldAndroid12CannotVouchForThePerson() {
        assertEquals(true, Opening.anyoneCanBeAndroid(31, "2022-12-05"))
        assertEquals(false, Opening.anyoneCanBeAndroid(31, "2023-01-01"))
        assertEquals("Android 11 et 17 ne sont pas touchés", false,
            Opening.anyoneCanBeAndroid(30, "2020-01-01") || Opening.anyoneCanBeAndroid(37, "2020-01-01"))
    }

    @Test fun theKeyFilms() = assertEquals(Opening.FILM, Opening.of(byIcon = true, film = false, bySystem = true))

    @Test fun theTileFilmsAndTheNotificationOnlyShows() {
        assertEquals(Opening.FILM, Opening.of(byIcon = false, film = true, bySystem = false))
        assertEquals(Opening.SHOW, Opening.of(byIcon = false, film = false, bySystem = false))
    }
}
