package org.temoin.essai

import org.junit.Assert.assertEquals
import org.junit.Test
import org.temoin.capture.Problem
import org.temoin.essai.take.Failure
import org.temoin.essai.take.TakeEvent
import org.temoin.essai.take.TakeEvent.Asked
import org.temoin.essai.take.TakeEvent.Broken
import org.temoin.essai.take.TakeEvent.FirstImage
import org.temoin.essai.take.TakeEvent.Repaired
import org.temoin.essai.take.TakeEvent.Saved
import org.temoin.essai.take.TakeEvent.Seen
import org.temoin.essai.take.TakeEvent.Stopping
import org.temoin.essai.take.TakeEvent.Trouble
import org.temoin.essai.take.TakeState
import org.temoin.essai.take.TakeState.Done
import org.temoin.essai.take.TakeState.Failed
import org.temoin.essai.take.TakeState.Finishing
import org.temoin.essai.take.TakeState.Ready
import org.temoin.essai.take.TakeState.Recording
import org.temoin.essai.take.TakeState.Starting
import org.temoin.essai.take.after

class TakeStateTest {
    private fun run(vararg events: TakeEvent, from: TakeState = Ready) = events.fold(from) { s, e -> s.after(e) }

    @Test fun anOrdinaryTake() {
        assertEquals(Starting(), run(Asked))
        assertEquals(Recording(5), run(Asked, FirstImage(5)))
        assertEquals(Finishing(), run(Asked, FirstImage(5), Stopping))
        assertEquals(Done("a"), run(Asked, FirstImage(5), Stopping, Saved("a")))
        assertEquals(Starting(), run(Asked, FirstImage(5), Stopping, Saved("a"), Asked))
    }

    /** L'écran ne dit jamais « ça filme » avant la première image. */
    @Test fun nothingIsFilmedBeforeTheFirstImage() =
        assertEquals(Starting(), run(Asked, Asked, Trouble(Problem.CAMERA_LOST)))

    @Test fun lateEventsChangeNothing() {
        val late = arrayOf(FirstImage(9), Asked, Trouble(Problem.CAMERA_LOST))
        assertEquals(Finishing(), run(Asked, FirstImage(5), Stopping, *late))
        assertEquals(Ready, run(FirstImage(5), Saved("a"), Stopping, Broken(Failure.CAMERA)))
        assertEquals(Recording(5), run(Asked, FirstImage(5), Seen))
    }

    @Test fun aRepairedIncidentDisappearsButNoSoundRemains() {
        val s = run(Asked, FirstImage(5), Trouble(Problem.NO_SOUND), Trouble(Problem.CAMERA_LOST))
        assertEquals(Recording(5, setOf(Problem.CAMERA_LOST), withoutSound = true), s)
        assertEquals(Recording(5, withoutSound = true), s.after(Repaired(Problem.CAMERA_LOST)))
    }

    /** Relecture du 28/12/2026 : le son revenu effaçait aussi la caméra perdue, et l'écran repassait au vert. */
    @Test fun oneRepairDoesNotHideAnotherIncident() {
        val both = run(Asked, FirstImage(5), Trouble(Problem.CAMERA_LOST), Trouble(Problem.SOUND_LOST)) as Recording
        assertEquals("le plus grave", Problem.CAMERA_LOST, both.problem)
        assertEquals(Problem.CAMERA_LOST, (both.after(Repaired(Problem.SOUND_LOST)) as Recording).problem)
        assertEquals(Problem.SOUND_LOST, (both.after(Repaired(Problem.CAMERA_LOST)) as Recording).problem)
    }

    @Test fun aRefusedMicrophoneIsKnownBeforeTheFirstImage() =
        assertEquals(Recording(5, withoutSound = true), run(Asked, Trouble(Problem.NO_SOUND), FirstImage(5)))

    @Test fun aFullPhoneIsRememberedUntilTheEnd() = assertEquals(
        Done("a", storageFull = true),
        run(Asked, FirstImage(5), Trouble(Problem.STORAGE_FULL), Repaired(Problem.PIECE_LOST), Stopping, Saved("a")),
    )

    @Test fun aFailureCanBeRetried() {
        assertEquals(Failed(Failure.CAMERA), run(Asked, Broken(Failure.CAMERA)))
        assertEquals(Starting(), run(Asked, Broken(Failure.CAMERA), Asked))
    }
}
