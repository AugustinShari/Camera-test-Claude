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

/** La prise arrêtée finit à part, en vrai temps. Sans attendre, elle ferait tomber l'essai suivant (02/01/2027). */
fun TemoinApp.ended() {
    val limit = System.currentTimeMillis() + 10_000
    while (takes.state.value is TakeState.Finishing && System.currentTimeMillis() < limit) Thread.sleep(20)
    check(takes.state.value !is TakeState.Finishing) { "toujours pas finie" }
}

/** Le premier lancement a été vu : Témoin s'ouvre sur Filmer. */
fun TemoinApp.known() = first.finish()
