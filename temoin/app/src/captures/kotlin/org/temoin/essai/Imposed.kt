package org.temoin.essai

import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.Shadows.shadowOf
import org.temoin.essai.take.TakeController
import org.temoin.essai.take.TakeState
import java.time.Duration

/** Impose l'état d'une prise, que seule une vraie caméra ferait avancer. */
@Suppress("UNCHECKED_CAST")
fun TemoinApp.impose(state: TakeState) {
    val flow = TakeController::class.java.getDeclaredField("flow").apply { isAccessible = true }
    (flow.get(takes) as MutableStateFlow<TakeState>).value = state
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
}

/** Le premier lancement a été vu : Témoin s'ouvre sur Filmer. */
fun TemoinApp.known() = first.finish()
