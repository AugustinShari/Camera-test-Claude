package org.temoin.essai.quick

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.temoin.contrat.Journal
import org.temoin.essai.send.Shelter
import org.temoin.essai.take.TakeState

/** Quand vibrer (décision D22) : toujours, seulement en cas de problème, ou jamais. */
enum class Vibration { ALWAYS, FAILURE, NEVER }

/**
 * Dit sans écran ce que devient la vidéo, d'où qu'elle soit lancée : court, la première image est enregistrée, ou la
 * personne vient d'arrêter ; long, la caméra ne filme pas, ou ne filme plus (téléphone plein) ; deux fois, la vidéo
 * est gardée mais ne part pas vers l'ordinateur. La personne peut le faire taire, pour rester discrète.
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

    fun started() = play("courte", once(150), wanted = state.value == Vibration.ALWAYS)
    fun stopped() = play("courte, arrêt", once(150), wanted = state.value == Vibration.ALWAYS)
    fun failed() = play("longue", once(900), wanted = state.value != Vibration.NEVER)
    private fun unsent() = play(
        "deux fois, gardée mais pas envoyée", VibrationEffect.createWaveform(TWICE, -1),
        wanted = state.value != Vibration.NEVER,
    )

    private fun once(ms: Long) = VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)

    /** Vibre au départ ou à l'échec de chaque prise, et à sa fin si rien ne part vers l'ordinateur. */
    suspend fun follow(takes: StateFlow<TakeState>, shelter: StateFlow<Shelter>) = coroutineScope {
        var before = takes.value
        var began = SystemClock.elapsedRealtime()
        // L'envoi est-il arrêté, et depuis quand l'est-il ou ne l'est-il plus ?
        val halted = shelter.map { it.halted }.distinctUntilChanged()
            .map { it to SystemClock.elapsedRealtime() }.stateIn(this)
        var watch: Job? = null // à part : l'écran oublie la dernière vidéo au bout de 6 s
        takes.collectLatest { now ->
            if (now.busy) watch?.cancel()
            if (before !is TakeState.Recording && now is TakeState.Recording) {
                began = SystemClock.elapsedRealtime()
                started()
            }
            val lost = now is TakeState.Failed && !now.why.kept // gardée : ce n'est pas « rien n'est filmé »
            if (before !is TakeState.Failed && lost) failed()
            before = now
            if (now is TakeState.Done) {
                watch?.cancel()
                watch = launch { if (stays(halted, began) { shelter.value.stuck(now.take) }) unsent() }
            }
            if (now is TakeState.Starting) {
                delay(4_000) // la caméra se fait attendre, prise par une autre application : rien n'est encore filmé
                failed()
            }
        }
    }

    /**
     * Cette vidéo terminée reste-t-elle sur le téléphone ? Un envoi qui rate reprend souvent en quelques secondes, par
     * un autre réseau : il doit être arrêté depuis [PATIENCE_MS], prise comprise. Un ordinateur éteint pendant la fin
     * de l'envoi ne se remarque, lui, qu'au bout de 45 s.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun stays(halted: Flow<Pair<Boolean, Long>>, began: Long, stuck: () -> Boolean): Boolean =
        withTimeoutOrNull(75_000) {
            halted.mapLatest { (now, since) ->
                val lasted = SystemClock.elapsedRealtime() - maxOf(since, began)
                if (now) delay((PATIENCE_MS - lasted).coerceAtLeast(1_500)) // jamais collée à celle de l'arrêt
                now && stuck()
            }.first { it }
        } ?: false

    /** Comme une alarme : une vibration de confort serait tue par le mode silencieux ou par un réglage. */
    private fun play(name: String, effect: VibrationEffect, wanted: Boolean) {
        journal.note("vibration", if (wanted) name else "$name, tue par le choix ${state.value}")
        if (!wanted) return
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION") // sa remplaçante n'existe que depuis Android 13
            vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }

    private companion object {
        const val WHEN = "quand"
        const val PATIENCE_MS = 12_000L
        val TWICE = longArrayOf(0, 400, 250, 400)
    }
}
