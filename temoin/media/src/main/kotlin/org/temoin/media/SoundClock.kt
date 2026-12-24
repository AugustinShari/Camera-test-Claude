package org.temoin.media

import java.util.Locale

/**
 * Heure de chaque bloc de son venu du micro. Le micro garde jusqu'à [bufferUs] de son en réserve : un bloc lu en retard
 * n'est pas un bloc perdu, et garde son heure. Seul un retard qui reste une fois la réserve vidée trahit du son perdu :
 * l'heure est alors recalée, un trou plutôt qu'un décalage avec l'image. À l'inverse, un bloc ne peut pas finir après
 * l'instant où on le reçoit : c'est que l'horloge avance, et ce bloc est écarté jusqu'à ce qu'elle soit juste.
 */
class SoundClock(private val rate: Int, private val bufferUs: Long, private var startUs: Long) {
    private var frames = 0L
    private var windowUs = Long.MIN_VALUE
    private var emptied = 0
    private var lag = Long.MAX_VALUE

    /** Total des trous laissés, et son reçu : dit d'où vient un son haché. */
    var holesUs = 0L
        private set
    var receivedUs = 0L
        private set

    /** Son écarté parce que l'horloge avançait. */
    var droppedUs = 0L
        private set

    val endUs get() = startUs + frames * 1_000_000L / rate

    /**
     * Heure du début d'un bloc de [n] échantillons, reçu à [nowUs] après [waitedUs] d'attente. Ne recule jamais ;
     * null si ce bloc est à écarter.
     */
    fun stamp(n: Int, nowUs: Long, waitedUs: Long): Long? {
        val lengthUs = n * 1_000_000L / rate
        val late = nowUs - (endUs + lengthUs)
        val waited = waitedUs > lengthUs / 2 // la réserve était vide : ce bloc vient d'être capté
        receivedUs += lengthUs
        if (late < -lengthUs / 2) {
            droppedUs += lengthUs
            return null
        }
        when {
            // Démarrage : le micro met parfois du temps à livrer son premier bloc.
            frames == 0L && waited && late > 0 -> startUs += late
            // Réserve débordée depuis longtemps : ne pas attendre de l'avoir vidée.
            late > bufferUs + 500_000 -> {
                skip(late - bufferUs)
                newWindow(nowUs)
            }
            else -> observe(nowUs, late, waited)
        }
        return endUs.also { frames += n }
    }

    private fun observe(nowUs: Long, late: Long, waited: Boolean) {
        if (windowUs == Long.MIN_VALUE) newWindow(nowUs)
        if (waited) emptied++
        lag = minOf(lag, late)
        if (nowUs - windowUs <= 1_000_000) return
        if (emptied >= 2 && lag > 100_000) skip(lag)
        newWindow(nowUs)
    }

    private fun skip(us: Long) {
        startUs += us
        holesUs += us
    }

    private fun newWindow(nowUs: Long) {
        windowUs = nowUs
        emptied = 0
        lag = Long.MAX_VALUE
    }

    override fun toString() =
        "%.1f s reçues du micro, %.1f s de trous, %.1f s écartées"
            .format(Locale.ROOT, receivedUs / 1e6, holesUs / 1e6, droppedUs / 1e6)
}
