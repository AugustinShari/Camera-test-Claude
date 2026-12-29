package org.temoin.essai.quick

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.temoin.contrat.Journal

/** Quand vibrer (décision D22) : toujours, seulement si rien n'est filmé, ou jamais. */
enum class Vibration { ALWAYS, FAILURE, NEVER }

/**
 * Dit sans écran si la vidéo est partie : court, la première image est enregistrée ; long, la
 * caméra ne filme pas, ou ne filme plus (téléphone plein). La personne peut le faire taire, pour rester discrète.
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
    fun failed() = play("longue", 900, wanted = state.value != Vibration.NEVER)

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
