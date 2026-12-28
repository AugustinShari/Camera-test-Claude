package org.temoin.essai.take

import org.temoin.capture.Problem

/** [ROOM] : filmé, mais plus assez de place pour en faire une seule vidéo. */
enum class Failure {
    ANDROID_REFUSED, CAMERA, STORAGE_FULL, FILE, ROOM;

    /** Filmé et gardé, même si la vidéo unique reste à faire. */
    val kept get() = this == FILE || this == ROOM
}

/** Le seul déroulement possible d'une prise. L'écran n'affiche que cela. */
sealed interface TakeState {
    data object Ready : TakeState
    data class Starting(val withoutSound: Boolean = false) : TakeState

    /** [since] : heure de la première image enregistrée (horloge du téléphone depuis son démarrage, en ms). */
    data class Recording(
        val since: Long, val problems: Set<Problem> = emptySet(), val withoutSound: Boolean = false,
    ) : TakeState {
        /** Le plus grave de ceux qui durent. */
        val problem get() = WORST.firstOrNull { it in problems }
    }
    data class Finishing(val storageFull: Boolean = false) : TakeState
    data class Done(val take: String, val storageFull: Boolean = false) : TakeState
    data class Failed(val why: Failure) : TakeState

    val filming get() = this is Starting || this is Recording
    val busy get() = filming || this is Finishing
}

sealed interface TakeEvent {
    data object Asked : TakeEvent
    data class FirstImage(val at: Long) : TakeEvent
    data class Trouble(val problem: Problem) : TakeEvent
    data class Repaired(val problem: Problem) : TakeEvent
    data object Stopping : TakeEvent
    data class Saved(val take: String) : TakeEvent
    data class Broken(val why: Failure) : TakeEvent
    data object Seen : TakeEvent
}

/** État suivant. Un événement déplacé dans l'état présent (image en retard, double appui) ne change rien. */
fun TakeState.after(event: TakeEvent): TakeState = when (event) {
    TakeEvent.Asked -> if (busy) this else TakeState.Starting()
    is TakeEvent.FirstImage ->
        if (this is TakeState.Starting) TakeState.Recording(event.at, emptySet(), withoutSound) else this
    is TakeEvent.Trouble -> when (this) {
        is TakeState.Starting -> if (event.problem == Problem.NO_SOUND) copy(withoutSound = true) else this
        is TakeState.Recording -> trouble(event.problem)
        else -> this
    }
    is TakeEvent.Repaired -> if (this is TakeState.Recording) copy(problems = problems - event.problem) else this
    TakeEvent.Stopping -> when (this) {
        is TakeState.Recording -> TakeState.Finishing(Problem.STORAGE_FULL in problems)
        is TakeState.Starting -> TakeState.Finishing()
        else -> this
    }
    is TakeEvent.Saved -> if (this is TakeState.Finishing) TakeState.Done(event.take, storageFull) else this
    is TakeEvent.Broken -> if (busy) TakeState.Failed(event.why) else this
    TakeEvent.Seen -> if (busy) this else TakeState.Ready
}

/** Ces vidéos viennent d'être supprimées : ce que l'écran dit ne vaut plus. [unmade] : celle qui restait à réunir. */
fun TakeState.outdated(gone: List<String>, unmade: String?): Boolean = when (this) {
    is TakeState.Done -> take in gone
    is TakeState.Failed -> why == Failure.STORAGE_FULL && gone.isNotEmpty() || why.kept && unmade in gone
    else -> false
}

/** L'absence de micro dure toute la prise, sans être un incident. */
private fun TakeState.Recording.trouble(p: Problem) =
    if (p == Problem.NO_SOUND) copy(withoutSound = true) else copy(problems = problems + p)

private val WORST = listOf(
    Problem.STORAGE_FULL, Problem.CAMERA_LOST, Problem.ENCODER_LOST, Problem.SOUND_LOST, Problem.PIECE_LOST,
)
