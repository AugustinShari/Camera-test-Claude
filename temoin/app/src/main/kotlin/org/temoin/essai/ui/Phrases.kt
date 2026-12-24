package org.temoin.essai.ui

import org.temoin.capture.Problem
import org.temoin.essai.R
import org.temoin.essai.take.Failure
import org.temoin.essai.take.TakeState
import java.util.Locale

/** La phrase d'état : une seule, choisie d'après l'état, jamais d'après un message. */
fun phrase(state: TakeState): Pair<Tone, Int> = when (state) {
    TakeState.Ready -> Tone.ALERT to R.string.no_computer
    is TakeState.Starting -> Tone.WAIT to R.string.starting
    is TakeState.Recording -> recording(state)
    is TakeState.Finishing -> Tone.WAIT to R.string.finishing
    is TakeState.Done -> if (state.storageFull) Tone.ALERT to R.string.done_full else Tone.WAIT to R.string.done
    is TakeState.Failed -> Tone.ALERT to when (state.why) {
        Failure.ANDROID_REFUSED -> R.string.failed_refused
        Failure.CAMERA -> R.string.failed_camera
        Failure.STORAGE_FULL -> R.string.failed_full
        Failure.FILE -> R.string.failed_file
    }
}

/** Étape 1 : aucun ordinateur ne peut être relié, donc rien n'est envoyé, et l'écran le dit. */
private fun recording(state: TakeState.Recording): Pair<Tone, Int> = when (state.problem) {
    Problem.CAMERA_LOST, Problem.ENCODER_LOST -> Tone.ALERT to R.string.problem_camera
    Problem.SOUND_LOST -> Tone.ALERT to R.string.problem_sound
    Problem.PIECE_LOST -> Tone.ALERT to R.string.problem_piece
    Problem.STORAGE_FULL -> Tone.ALERT to R.string.done_full
    Problem.NO_SOUND, null ->
        Tone.ALERT to if (state.withoutSound) R.string.problem_no_sound else R.string.nothing_sent
}

/** 01:16, ou 1:02:03 au-delà d'une heure. */
fun clockText(ms: Long): String {
    val s = maxOf(0, ms) / 1000
    return if (s < 3600) "%02d:%02d".format(Locale.ROOT, s / 60, s % 60)
    else "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
}
