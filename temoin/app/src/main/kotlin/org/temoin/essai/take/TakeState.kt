package org.temoin.essai.take

import org.temoin.capture.Problem

enum class Failure { ANDROID_REFUSED, CAMERA, STORAGE_FULL, FILE }

/** Le seul déroulement possible d'une prise. L'écran n'affiche que cela. */
sealed interface TakeState {
    data object Ready : TakeState
    data class Starting(val withoutSound: Boolean = false) : TakeState

    /** [since] : heure de la première image enregistrée (horloge du téléphone depuis son démarrage, en ms). */
    data class Recording(val since: Long, val problem: Problem? = null, val withoutSound: Boolean = false) : TakeState
    data class Finishing(val storageFull: Boolean = false) : TakeState
    data class Done(val take: String, val storageFull: Boolean = false) : TakeState
    data class Failed(val why: Failure) : TakeState

    val filming get() = this is Starting || this is Recording
    val busy get() = filming || this is Finishing
}

sealed interface TakeEvent {
    data object Asked : TakeEvent
    data class FirstImage(val at: Long) : TakeEvent
    data class Trouble(val problem: Problem?) : TakeEvent
    data object Stopping : TakeEvent
    data class Saved(val take: String) : TakeEvent
    data class Broken(val why: Failure) : TakeEvent
    data object Seen : TakeEvent
}

/** État suivant. Un événement déplacé dans l'état présent (image en retard, double appui) ne change rien. */
fun TakeState.after(event: TakeEvent): TakeState = when (event) {
    TakeEvent.Asked -> if (busy) this else TakeState.Starting()
    is TakeEvent.FirstImage ->
        if (this is TakeState.Starting) TakeState.Recording(event.at, null, withoutSound) else this
    is TakeEvent.Trouble -> when (this) {
        is TakeState.Starting -> if (event.problem == Problem.NO_SOUND) copy(withoutSound = true) else this
        is TakeState.Recording -> trouble(event.problem)
        else -> this
    }
    TakeEvent.Stopping -> when (this) {
        is TakeState.Recording -> TakeState.Finishing(problem == Problem.STORAGE_FULL)
        is TakeState.Starting -> TakeState.Finishing()
        else -> this
    }
    is TakeEvent.Saved -> if (this is TakeState.Finishing) TakeState.Done(event.take, storageFull) else this
    is TakeEvent.Broken -> if (busy) TakeState.Failed(event.why) else this
    TakeEvent.Seen -> if (busy) this else TakeState.Ready
}

/** Un incident réparé s'efface ; l'absence de micro, elle, dure toute la prise. */
private fun TakeState.Recording.trouble(p: Problem?) = when {
    p == Problem.NO_SOUND -> copy(withoutSound = true)
    problem == Problem.STORAGE_FULL -> this
    else -> copy(problem = p)
}
