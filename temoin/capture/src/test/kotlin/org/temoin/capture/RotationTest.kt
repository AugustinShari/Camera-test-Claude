package org.temoin.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class RotationTest {
    private val back = 90 // montage habituel des deux capteurs, celui du Galaxy S25 Ultra compris
    private val front = 270

    @Test fun phoneUprightIsUnchanged() {
        assertEquals(90, Rotation.forVideo(back, 0, front = false))
        assertEquals(270, Rotation.forVideo(front, 0, front = true))
    }

    /** Défaut vu en vrai le 24/12/2026 : la vidéo filmée téléphone couché ne se lisait pas à l'horizontale. */
    @Test fun phoneOnItsSideGivesALandscapeVideo() {
        assertEquals(0, Rotation.forVideo(back, 270, front = false)) // haut du téléphone à gauche
        assertEquals(180, Rotation.forVideo(back, 90, front = false)) // haut du téléphone à droite
        assertEquals(0, Rotation.forVideo(front, 270, front = true))
        assertEquals(180, Rotation.forVideo(front, 90, front = true))
        assertEquals(270, Rotation.forVideo(back, 180, front = false))
    }

    /** Défaut vu en vrai le 24/12/2026, puis sur téléphone virtuel : l'aperçu était écrasé téléphone couché. */
    @Test fun previewKeepsItsShapeWhenThePhoneLies() {
        for ((sensor, isFront) in listOf(back to false, front to true)) {
            for (upright in listOf(0, 2)) assertEquals(90, Rotation.forScreen(sensor, upright, isFront) % 180)
            for (lying in listOf(1, 3)) assertEquals(0, Rotation.forScreen(sensor, lying, isFront) % 180)
        }
    }

    @Test fun smallMovesDoNotTurnTheVideo() {
        assertEquals(0, Rotation.snap(50, 0))
        assertEquals(0, Rotation.snap(310, 0))
        assertEquals(90, Rotation.snap(70, 0))
        assertEquals(270, Rotation.snap(290, 0))
        assertEquals(90, Rotation.snap(40, 90))
        assertEquals(0, Rotation.snap(359, 270))
        assertEquals(180, Rotation.snap(180, 0))
    }

    @Test fun phoneLyingFlatKeepsTheLastKnownSide() = assertEquals(270, Rotation.snap(-1, 270))

    @Test fun screenRotationIsCountedTheOtherWay() =
        assertEquals(listOf(0, 270, 180, 90), (0..3).map(Rotation::ofDisplay))
}
