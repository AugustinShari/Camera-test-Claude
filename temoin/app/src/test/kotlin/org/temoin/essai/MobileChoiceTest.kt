package org.temoin.essai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.temoin.envoi.Allowed
import org.temoin.essai.send.Mobile
import org.temoin.essai.send.MobileChoice

/** Décision D17 : ce qui part en 4G ou 5G. */
class MobileChoiceTest {
    @Test fun inWifiEverythingAlwaysLeaves() {
        for (what in Mobile.entries) assertEquals(Allowed.ALL, MobileChoice(what).allowed(metered = false))
    }

    @Test fun onMobileDataThePersonDecides() {
        assertEquals("sans rien choisir", Allowed.LIGHT_ONLY, MobileChoice().allowed(metered = true))
        assertEquals(Allowed.LIGHT_FIRST, MobileChoice(Mobile.BOTH).allowed(metered = true))
        assertEquals(Allowed.HIGH_ONLY, MobileChoice(Mobile.HIGH).allowed(metered = true))
    }

    @Test fun theLightCopyIsHdUnlessAskedOtherwise() {
        assertEquals(1280, MobileChoice().lightWidth)
        assertEquals(640, MobileChoice(hd = false).lightWidth)
        assertNull("haute qualité seulement", MobileChoice(Mobile.HIGH).lightWidth)
    }

    @Test fun theCostIsTheSumOfWhatLeaves() {
        val small = MobileChoice(hd = false)
        assertEquals(small.megabytes + MobileChoice(Mobile.HIGH).megabytes, small.copy(what = Mobile.BOTH).megabytes)
        assertEquals("la taille n'y change rien", MobileChoice(Mobile.HIGH), MobileChoice(Mobile.HIGH, true))
        assertEquals(MobileChoice(Mobile.HIGH).megabytes, MobileChoice(Mobile.HIGH, false).megabytes)
    }
}
