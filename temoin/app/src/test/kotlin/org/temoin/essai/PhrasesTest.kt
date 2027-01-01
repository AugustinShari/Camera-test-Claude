package org.temoin.essai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.temoin.capture.Problem
import org.temoin.envoi.Link
import org.temoin.essai.send.Shelter
import org.temoin.essai.take.TakeState
import org.temoin.essai.ui.Leads
import org.temoin.essai.ui.Phrase
import org.temoin.essai.ui.Tone
import org.temoin.essai.ui.phrase
import org.temoin.essai.ui.stillSending

/** La phrase d'état dit toujours la vérité (cahier des charges, section 5). */
class PhrasesTest {
    private val filming = TakeState.Recording(0)
    private fun during(s: Shelter, filmed: Long = 10_000) = phrase(filming, s, filmed)!!

    /** « À l'abri » n'est jamais affiché avant la confirmation de l'ordinateur. */
    @Test fun safeOnlyAfterConfirmation() {
        for (link in Link.entries) {
            val p = during(Shelter(link, take = "a", safeUntilMs = 0))
            assertTrue("$link : $p", p.tone != Tone.GOOD && p.until == null)
        }
        assertEquals(Phrase(Tone.GOOD, R.string.safe_until, 8_000), during(Shelter(Link.GOOD, safeUntilMs = 8_000)))
    }

    @Test fun aLateSendingIsSaid() =
        assertEquals(
            Phrase(Tone.WAIT, R.string.safe_late, 8_000), during(Shelter(Link.GOOD, safeUntilMs = 8_000), 24_000),
        )

    @Test fun neverGreenWithoutTheComputer() {
        for (link in listOf(null, Link.SILENT, Link.FULL, Link.PASSWORD, Link.STRANGER)) {
            assertTrue("$link", during(Shelter(link, safeUntilMs = 8_000)).tone != Tone.GOOD)
        }
        assertEquals(R.string.nothing_sent, during(Shelter(null)).text)
        assertEquals(R.string.sending_offline, during(Shelter(Link.SILENT, online = false)).text)
        assertEquals(R.string.sending_silent, during(Shelter(Link.SILENT, online = true)).text)
    }

    /** Sans micro, la personne sait quand même si l'image est à l'abri. */
    @Test fun withoutSoundTheSendingIsStillTold() {
        val mute = TakeState.Recording(0, withoutSound = true)
        assertEquals(R.string.problem_no_sound, phrase(mute, Shelter(null))!!.text)
        assertEquals(R.string.safe_no_sound, phrase(mute, Shelter(Link.GOOD, safeUntilMs = 4_000), 5_000)!!.text)
        assertEquals(R.string.sending_offline, phrase(mute, Shelter(Link.SILENT, online = false))!!.text)
    }

    @Test fun aCameraProblemComesFirst() = assertEquals(
        R.string.problem_camera, phrase(TakeState.Recording(0, setOf(Problem.CAMERA_LOST)), Shelter(Link.GOOD))!!.text,
    )

    @Test fun beforeATakeOnlyProblemsAreTold() {
        assertNull(phrase(TakeState.Ready, Shelter(Link.GOOD)))
        assertNull(phrase(TakeState.Ready, Shelter(Link.UNKNOWN)))
        for (link in listOf(null, Link.SILENT, Link.FULL, Link.PASSWORD, Link.STRANGER)) {
            assertTrue("$link", phrase(TakeState.Ready, Shelter(link))!!.tone != Tone.GOOD)
        }
    }

    @Test fun afterATakeSafeOnlyWhenEverythingArrived() {
        val done = TakeState.Done("a")
        val going = Shelter(Link.GOOD, take = "a", safeUntilMs = 60_000)
        assertEquals(R.string.done_sending, phrase(done, going)!!.text)
        assertTrue(stillSending(done, going))
        val whole = going.copy(arrived = setOf("a"))
        assertEquals(Phrase(Tone.GOOD, R.string.done_safe), phrase(done, whole))
        assertFalse(stillSending(done, whole))
        assertEquals("une autre prise est arrivée, pas celle-ci",
            R.string.done_sending, phrase(done, going.copy(arrived = setOf("b")))!!.text)
        val light = going.copy(light = setOf("a"))
        assertEquals("la suite arrive", Phrase(Tone.GOOD, R.string.done_light_next), phrase(done, light))
        assertTrue("dit jusqu'au bout", stillSending(done, light))
        for (link in listOf(Link.SILENT, Link.FULL, Link.PASSWORD, Link.STRANGER)) assertEquals("rien ne suit : $link",
            Phrase(Tone.WAIT, R.string.done_light_later), phrase(done, light.copy(link = link)))
        val street = light.copy(waitsWifi = true)
        assertEquals(Phrase(Tone.GOOD, R.string.done_light), phrase(done, street))
        assertFalse("le téléphone peut s'éteindre", stillSending(done, street))
        assertEquals(R.string.done_later, phrase(done, going.copy(link = Link.SILENT))!!.text)
        assertEquals("sans ordinateur, rien ne part",
            Phrase(Tone.ALERT, R.string.done), phrase(done, Shelter(null)))
        for (link in listOf(Link.PASSWORD, Link.STRANGER)) assertEquals("rien ne repartira tout seul",
            Phrase(Tone.ALERT, R.string.done_refused, leads = Leads.SETTINGS), phrase(done, going.copy(link = link)))
    }

    /** Une alerte qui dit quoi faire y mène. Pendant une prise, aucune ne se touche : on quitterait l'image (D9). */
    @Test fun anAlertLeadsToItsRepairButNeverWhileFilming() {
        for (link in listOf(null, Link.PASSWORD, Link.STRANGER))
            assertEquals("$link", Leads.SETTINGS, phrase(TakeState.Ready, Shelter(link))!!.leads)
        assertEquals(Leads.MICROPHONE, phrase(TakeState.Ready, Shelter(Link.GOOD, mute = true))!!.leads)
        for (link in Link.entries + null) for (mute in listOf(false, true)) {
            val filming = TakeState.Recording(0, withoutSound = mute)
            assertNull("$link", phrase(filming, Shelter(link, mute = mute), 9)!!.leads)
            assertNull("$link", phrase(TakeState.Starting(mute), Shelter(link, mute = mute))!!.leads)
        }
    }

    /** Micro non autorisé : dit avant de filmer, sauf si l'ordinateur demande un geste. */
    @Test fun aVideoWithoutSoundIsSaidBefore() {
        for (link in listOf(null, Link.GOOD, Link.SILENT)) {
            assertEquals(R.string.before_no_sound, phrase(TakeState.Ready, Shelter(link, mute = true))!!.text)
        }
        assertEquals(R.string.before_password, phrase(TakeState.Ready, Shelter(Link.PASSWORD, mute = true))!!.text)
    }
}
