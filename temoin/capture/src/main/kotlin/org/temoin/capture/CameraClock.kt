package org.temoin.capture

import android.os.SystemClock
import org.temoin.contrat.Journal

/** Ramène l'heure des images sur celle du son, quelle que soit l'horloge choisie par le fabricant de la caméra. */
internal class CameraClock(private val journal: Journal) {
    private var shiftUs: Long? = null

    @Synchronized
    fun onSoundClock(ptsUs: Long): Long {
        val now = nowUs()
        shiftUs?.let { if (now - (ptsUs + it) in -1_000_000L..8_000_000L) return ptsUs + it }
        val shift = shift(ptsUs, now, SystemClock.elapsedRealtimeNanos() / 1000)
        journal.note("horloge", "image à $ptsUs µs, son à $now, correction $shift µs")
        shiftUs = shift
        return ptsUs + shift
    }

    companion object {
        fun nowUs() = System.nanoTime() / 1000

        /**
         * Une image vient d'être filmée : si son heure n'est pas celle de l'instant, la caméra compte autrement (temps
         * depuis le démarrage, veille comprise, ou horloge à elle). Sans correction, rien ne serait écrit.
         */
        fun shift(ptsUs: Long, monotonicUs: Long, bootUs: Long): Long {
            val recent = -200_000L..3_000_000L
            return when {
                monotonicUs - ptsUs in recent -> 0
                bootUs - ptsUs in recent -> monotonicUs - bootUs
                else -> monotonicUs - ptsUs
            }
        }
    }
}
