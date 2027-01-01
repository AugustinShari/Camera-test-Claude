package org.temoin.essai.stop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.temoin.essai.CameraWindow

/** Ce qui est tapé sur le clavier de Témoin. Un code à la fois, regardé hors du fil de l'écran. */
class TypedCode(private val window: CameraWindow) {
    /** Le dernier code tapé était mauvais. */
    var wrong by mutableStateOf(false)
        private set

    /** Un code est regardé. */
    var busy by mutableStateOf(false)
        private set

    /** Le clavier s'ouvre : l'erreur de la fois d'avant ne compte plus. Les essais ratés, eux, restent comptés. */
    fun fresh() { wrong = false }

    fun type(code: String, good: () -> Unit) {
        if (busy) return
        busy = true
        window.lifecycleScope.launch {
            try {
                when (withContext(Dispatchers.Default) { window.app.stopCode.attempt(code) }) {
                    Answer.GOOD -> good()
                    Answer.WRONG -> wrong = true
                    Answer.WAIT -> Unit // l'écran compte les secondes
                }
            } finally {
                busy = false
            }
        }
    }
}
