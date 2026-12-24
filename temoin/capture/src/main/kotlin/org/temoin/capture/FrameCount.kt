package org.temoin.capture

/** Compte les images reçues et celles qui manquent, d'après leur heure. Sert au diagnostic. */
class FrameCount(fps: Int = 30) {
    private val stepUs = 1_000_000L / fps

    /** Heure de la dernière image enregistrée, sur l'horloge du son. */
    @Volatile var lastUs = -1L
        private set
    var images = 0L
        private set
    var lost = 0L
        private set
    var longestGapUs = 0L
        private set

    /** Renvoie le trou qui précède cette image s'il dépasse une demi-seconde, 0 sinon. */
    @Synchronized
    fun add(ptsUs: Long): Long {
        val gap = if (lastUs < 0) 0 else ptsUs - lastUs
        images++
        lastUs = maxOf(lastUs, ptsUs)
        if (gap <= stepUs * 3 / 2) return 0
        lost += (gap + stepUs / 2) / stepUs - 1
        longestGapUs = maxOf(longestGapUs, gap)
        return if (gap > 500_000) gap else 0
    }

    @Synchronized
    override fun toString() = "$images images, $lost perdues, plus long trou ${longestGapUs / 1000} ms"
}
