package org.temoin.essai.take

import android.content.Context
import android.view.OrientationEventListener
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.temoin.capture.Rotation

/**
 * Façon dont le téléphone est tenu, d'après son capteur de mouvement et non d'après l'écran : une personne dont la
 * rotation automatique est coupée filme aussi téléphone couché.
 */
class DeviceTilt(context: Context) {
    private var known: Int? = null
    private val listener = object : OrientationEventListener(context) {
        override fun onOrientationChanged(degrees: Int) {
            if (degrees == ORIENTATION_UNKNOWN) return
            known = Rotation.snap(degrees, known ?: ((degrees + 45) / 90 * 90 % 360))
        }
    }

    fun start() = listener.enable()

    /** Attend la première mesure, un court instant : posé à plat, le téléphone n'en donnera pas. */
    suspend fun settle() {
        withTimeoutOrNull(SETTLE_MS) { while (known == null) delay(10) }
    }

    fun stop() = listener.disable()

    /** En degrés. [quarterTurns] : sens de l'écran, seul indice tant que le téléphone est resté à plat. */
    fun degrees(quarterTurns: Int): Int = known ?: Rotation.ofDisplay(quarterTurns)

    private companion object { const val SETTLE_MS = 400L }
}
