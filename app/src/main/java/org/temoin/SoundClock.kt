package org.temoin

/**
 * Heure de chaque bloc de son venu du micro. Le micro garde jusqu'à [bufferUs] de son en réserve : un bloc lu en retard n'est pas un bloc perdu, et garde son
 * heure. Seul un retard qui reste une fois la réserve vidée trahit du son perdu : l'heure est alors recalée, un trou plutôt qu'un décalage avec l'image.
 */
class SoundClock(private val rate: Int, private val bufferUs: Long, private var startUs: Long) {
    private var frames = 0L
    private var windowUs = Long.MIN_VALUE
    private var emptied = 0
    private var lag = Long.MAX_VALUE

    /** Total des trous laissés, et son reçu : dit d'où vient un son haché. */
    var holesUs = 0L; private set
    private var receivedUs = 0L
    override fun toString() = "%.1f s reçues du micro, %.1f s de trous".format(java.util.Locale.ROOT, receivedUs / 1e6, holesUs / 1e6)

    val endUs get() = startUs + frames * 1_000_000L / rate

    /** Heure du début d'un bloc de [n] images de son, reçu à [nowUs] après avoir attendu [waitedUs]. Ne recule jamais. */
    fun stamp(n: Int, nowUs: Long, waitedUs: Long): Long {
        val lenUs = n * 1_000_000L / rate
        val late = nowUs - (endUs + lenUs)
        val waited = waitedUs > lenUs / 2 // la réserve était vide : ce bloc vient d'être capté
        when {
            // Démarrage : le micro met parfois du temps à livrer son premier bloc.
            frames == 0L && waited && late > 0 -> startUs += late
            // Réserve débordée depuis longtemps : ne pas attendre de l'avoir vidée.
            late > bufferUs + 500_000 -> { skip(late - bufferUs); newWindow(nowUs) }
            else -> {
                if (windowUs == Long.MIN_VALUE) newWindow(nowUs)
                if (waited) emptied++
                lag = minOf(lag, late)
                if (nowUs - windowUs > 1_000_000) {
                    if (emptied >= 2 && lag > 100_000) skip(lag)
                    newWindow(nowUs)
                }
            }
        }
        receivedUs += lenUs
        return endUs.also { frames += n }
    }

    private fun skip(us: Long) { startUs += us; holesUs += us }

    private fun newWindow(nowUs: Long) { windowUs = nowUs; emptied = 0; lag = Long.MAX_VALUE }
}
