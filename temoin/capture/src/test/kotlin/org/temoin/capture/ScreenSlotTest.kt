package org.temoin.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenSlotTest {
    private val slot = ScreenSlot<String>()

    /** Défaut vu en vrai le 24/12/2026 (Galaxy S25 Ultra) : aperçu absent après avoir couché le téléphone. */
    @Test fun theOldScreenLeavingLateDoesNotEraseTheNewOne() {
        slot.arrive("droit")
        slot.arrive("couché")
        assertFalse(slot.leave("droit"))
        assertEquals("couché", slot.current)
    }

    @Test fun theScreenInPlaceCanLeave() {
        slot.arrive("droit")
        assertTrue(slot.leave("droit"))
        assertNull(slot.current)
    }
}
