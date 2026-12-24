package org.temoin.capture

import org.junit.Assert.assertEquals
import org.junit.Test

/** L'heure des images doit être celle du son, quelle que soit l'horloge choisie par le fabricant de la caméra. */
class CameraClockTest {
    private val mono = 50_000_000_000L // le téléphone a 50 000 s de marche…
    private val boot = 90_000_000_000L // … et 40 000 s de veille en plus

    @Test fun usualClockIsLeftAlone() {
        assertEquals(0L, CameraClock.shift(mono - 80_000, mono, boot))
        assertEquals(0L, CameraClock.shift(mono - 2_500_000, mono, boot)) // encodeur en retard
        assertEquals(0L, CameraClock.shift(mono - 80_000, mono, mono)) // jamais mis en veille
    }

    @Test fun clockCountingSleepIsBroughtBackExactly() =
        assertEquals(mono - boot, CameraClock.shift(boot - 80_000, mono, boot))

    @Test fun unknownClockStartsNow() {
        assertEquals(mono, CameraClock.shift(0, mono, boot))
        val calendar = 1_700_000_000_000_000 // date du calendrier
        assertEquals(mono - calendar, CameraClock.shift(calendar, mono, boot))
    }
}
