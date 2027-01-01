package org.temoin.essai.ui

import androidx.annotation.StringRes
import org.temoin.capture.Problem
import org.temoin.envoi.Link
import org.temoin.essai.R
import org.temoin.essai.send.Shelter
import org.temoin.essai.take.Failure
import org.temoin.essai.take.TakeState
import java.util.Locale

/** Où mène une alerte que l'on touche : Réglages de Témoin, ou ceux du téléphone pour le micro. */
enum class Leads { SETTINGS, MICROPHONE }

/**
 * La phrase d'état : une seule, choisie d'après l'état, jamais d'après un message. [until] : durée citée, en ms.
 * [leads] : ce que la toucher ouvre. Jamais pendant une prise : rien à toucher que le bouton rouge (D9).
 */
data class Phrase(val tone: Tone, @StringRes val text: Int, val until: Long? = null, val leads: Leads? = null)

/** Retard à partir duquel l'écran le dit : au-delà, un téléphone arraché perdrait plus que les dernières secondes. */
private const val LATE_MS = 15_000L

/** [filmedMs] : durée de la prise en cours. Null : tout va bien, rien à dire. */
fun phrase(state: TakeState, shelter: Shelter, filmedMs: Long = 0): Phrase? = when (state) {
    TakeState.Ready -> before(shelter)
    is TakeState.Starting -> Phrase(Tone.WAIT, R.string.starting)
    is TakeState.Recording -> during(state, shelter, filmedMs)
    is TakeState.Finishing -> Phrase(Tone.WAIT, R.string.finishing)
    is TakeState.Done -> if (state.storageFull) Phrase(Tone.ALERT, R.string.done_full) else after(state, shelter)
    is TakeState.Failed -> Phrase(Tone.ALERT, why(state.why))
}

/** Ce qui a raté, et quoi faire. */
@StringRes
fun why(failure: Failure) = when (failure) {
    Failure.ANDROID_REFUSED -> R.string.failed_refused
    Failure.CAMERA -> R.string.failed_camera
    Failure.STORAGE_FULL -> R.string.failed_full
    Failure.FILE -> R.string.failed_file
    Failure.ROOM -> R.string.failed_room
}

/** Avant la prise, l'écran ne parle que d'un problème. */
private fun before(s: Shelter): Phrase? = when {
    s.link == Link.FULL -> Phrase(Tone.ALERT, R.string.before_full)
    s.link == Link.PASSWORD -> Phrase(Tone.ALERT, R.string.before_password, leads = Leads.SETTINGS)
    s.link == Link.STRANGER -> Phrase(Tone.ALERT, R.string.before_stranger, leads = Leads.SETTINGS)
    s.mute -> Phrase(Tone.ALERT, R.string.before_no_sound, leads = Leads.MICROPHONE)
    s.link == null -> Phrase(Tone.ALERT, R.string.no_computer, leads = Leads.SETTINGS)
    s.link == Link.SILENT -> Phrase(Tone.WAIT, if (s.online) R.string.before_silent else R.string.before_offline)
    else -> null
}

private fun during(state: TakeState.Recording, s: Shelter, filmedMs: Long): Phrase = when (state.problem) {
    Problem.CAMERA_LOST, Problem.ENCODER_LOST -> Phrase(Tone.ALERT, R.string.problem_camera)
    Problem.SOUND_LOST -> Phrase(Tone.ALERT, R.string.problem_sound)
    Problem.PIECE_LOST -> Phrase(Tone.ALERT, R.string.problem_piece)
    Problem.STORAGE_FULL -> Phrase(Tone.ALERT, R.string.done_full)
    Problem.NO_SOUND, null -> sending(s, filmedMs, state.withoutSound)
}

private fun sending(s: Shelter, filmedMs: Long, withoutSound: Boolean): Phrase = when (s.link) {
    null -> Phrase(Tone.ALERT, if (withoutSound) R.string.problem_no_sound else R.string.nothing_sent)
    Link.UNKNOWN, Link.GOOD -> when {
        s.safeUntilMs == 0L && withoutSound -> Phrase(Tone.ALERT, R.string.problem_no_sound)
        s.safeUntilMs == 0L -> Phrase(Tone.WAIT, R.string.sending_starts)
        filmedMs - s.safeUntilMs > LATE_MS -> Phrase(Tone.WAIT, R.string.safe_late, s.safeUntilMs)
        withoutSound -> Phrase(Tone.GOOD, R.string.safe_no_sound, s.safeUntilMs)
        else -> Phrase(Tone.GOOD, R.string.safe_until, s.safeUntilMs)
    }
    Link.SILENT -> Phrase(Tone.WAIT, if (s.online) R.string.sending_silent else R.string.sending_offline)
    Link.FULL -> Phrase(Tone.ALERT, R.string.sending_full)
    Link.PASSWORD, Link.STRANGER -> Phrase(Tone.ALERT, R.string.nothing_sent)
}

private fun after(state: TakeState.Done, s: Shelter): Phrase = when {
    state.take in s.arrived -> Phrase(Tone.GOOD, R.string.done_safe)
    s.link != null && s.done(state.take) -> Phrase(Tone.GOOD, R.string.done_light)
    s.link == null -> Phrase(Tone.ALERT, R.string.done)
    state.take in s.light && stillSending(state, s) -> Phrase(Tone.GOOD, R.string.done_light_next)
    state.take in s.light -> Phrase(Tone.WAIT, R.string.done_light_later)
    stillSending(state, s) -> Phrase(Tone.WAIT, R.string.done_sending)
    s.refused -> Phrase(Tone.ALERT, R.string.done_refused, leads = Leads.SETTINGS)
    else -> Phrase(Tone.WAIT, R.string.done_later)
}

/** La fin de la dernière vidéo est en train de partir : l'écran le dit jusqu'au bout. */
fun stillSending(state: TakeState, s: Shelter) = state is TakeState.Done && state.take == s.take &&
    !s.done(state.take) && (s.link == Link.GOOD || s.link == Link.UNKNOWN)

/** 01:16, ou 1:02:03 au-delà d'une heure. */
fun clockText(ms: Long): String {
    val s = maxOf(0, ms) / 1000
    return if (s < 3600) "%02d:%02d".format(Locale.ROOT, s / 60, s % 60)
    else "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
}
