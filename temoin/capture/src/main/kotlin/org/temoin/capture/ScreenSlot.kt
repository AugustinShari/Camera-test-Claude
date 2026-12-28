package org.temoin.capture

/**
 * Où montrer l'image, et de quelle caméra. Quand le téléphone tourne, la nouvelle surface peut s'annoncer avant que
 * l'ancienne ne parte. Et quand la fenêtre rapide se ferme, celle d'en dessous revient sans se réannoncer : son
 * image n'avait pas disparu (Samsung, téléphone verrouillé). La dernière arrivée encore vivante est donc en place.
 */
internal class ScreenSlot<C : Any, S : Any>(private val alive: (S) -> Boolean) {
    private val shown = ArrayList<Pair<C, S>>()
    val current: Pair<C, S>? get() = shown.lastOrNull { alive(it.second) }

    fun arrive(camera: C, surface: S) {
        shown.removeAll { it.second === surface || !alive(it.second) }
        shown += camera to surface
    }

    /** Faux si une autre surface avait déjà pris la place : il n'y a alors rien à changer. */
    fun leave(surface: S): Boolean {
        val before = shown.lastOrNull()
        shown.removeAll { it.second === surface }
        return before?.second === surface
    }
}
