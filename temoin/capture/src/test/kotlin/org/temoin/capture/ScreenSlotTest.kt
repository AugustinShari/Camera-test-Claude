package org.temoin.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenSlotTest {
    private val dead = HashSet<String>()
    private val slot = ScreenSlot<String, String> { it !in dead }

    /** Défaut vu en vrai le 24/12/2026 (Galaxy S25 Ultra) : aperçu absent après avoir couché le téléphone. */
    @Test fun theOldScreenLeavingLateDoesNotEraseTheNewOne() {
        slot.arrive("arrière", "droit")
        slot.arrive("arrière", "couché")
        assertFalse(slot.leave("droit"))
        assertEquals("arrière" to "couché", slot.current)
    }

    @Test fun theScreenInPlaceCanLeave() {
        slot.arrive("arrière", "droit")
        assertTrue(slot.leave("droit"))
        assertNull(slot.current)
    }

    /** Relecture du 28/12/2026 : après une prise téléphone verrouillé, Témoin serait revenu avec une image noire. */
    @Test fun theWindowUnderneathComesBackWithItsOwnCamera() {
        slot.arrive("avant", "Témoin")
        slot.arrive("arrière", "fenêtre rapide")
        assertTrue(slot.leave("fenêtre rapide"))
        assertEquals("avant" to "Témoin", slot.current)
    }

    @Test fun aDestroyedScreenNeverComesBack() {
        slot.arrive("arrière", "Témoin")
        slot.arrive("arrière", "fenêtre rapide")
        dead += "Témoin"
        slot.leave("fenêtre rapide")
        assertNull(slot.current)
    }
}
