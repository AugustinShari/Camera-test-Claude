package org.temoin.essai.quick

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import org.temoin.contrat.Journal
import org.temoin.essai.take.TakeState

/** Quand vibrer (décision D22) : toujours, seulement si rien n'est filmé, ou jamais. */
enum class Vibration { ALWAYS, FAILURE, NEVER }

/**
 * Dit sans écran ce que devient la vidéo, d'où qu'elle soit lancée : court, la première image est enregistrée, ou la
 * personne vient d'arrêter ; long, la caméra ne filme pas, ou ne filme plus (téléphone plein). La personne peut le
 * faire taire, pour rester discrète.
 */
class Buzz(context: Context, private val journal: Journal) {
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val saved = context.getSharedPreferences("vibration", Context.MODE_PRIVATE)
    private val flow = MutableStateFlow(
        Vibration.entries.find { it.name == saved.getString(WHEN, null) } ?: Vibration.ALWAYS,
    )
    val state: StateFlow<Vibration> = flow.asStateFlow()

    fun choose(choice: Vibration) {
        saved.edit().putString(WHEN, choice.name).apply()
        journal.note("vibration", "choisi : $choice")
        flow.value = choice
    }

    fun started() = play("courte", 150, wanted = state.value == Vibration.ALWAYS)
    fun stopped() = play("courte, arrêt", 150, wanted = state.value == Vibration.ALWAYS)
    fun failed() = play("longue", 900, wanted = state.value != Vibration.NEVER)

    /** Vibre au départ ou à l'échec de chaque prise. */
    suspend fun follow(takes: StateFlow<TakeState>) {
        var before = takes.value
        takes.collectLatest { now ->
            if (before !is TakeState.Recording && now is TakeState.Recording) started()
            val lost = now is TakeState.Failed && !now.why.kept // gardée : ce n'est pas « rien n'est filmé »
            if (before !is TakeState.Failed && lost) failed()
            before = now
            if (now is TakeState.Starting) {
                delay(4_000) // la caméra se fait attendre, prise par une autre application : rien n'est encore filmé
                failed()
            }
        }
    }

    /** Comme une alarme : une vibration de confort serait tue par le mode silencieux ou par un réglage. */
    private fun play(name: String, ms: Long, wanted: Boolean) {
        journal.note("vibration", if (wanted) name else "$name, tue par le choix ${state.value}")
        if (!wanted) return
        val effect = VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION") // sa remplaçante n'existe que depuis Android 13
            vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }

    private companion object {
        const val WHEN = "quand"
    }
}
