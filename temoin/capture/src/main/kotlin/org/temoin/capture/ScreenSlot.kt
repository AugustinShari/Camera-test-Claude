package org.temoin.capture

/**
 * La surface de l'écran où montrer l'image. Quand le téléphone tourne, la nouvelle surface peut s'annoncer avant que
 * l'ancienne ne parte : seule celle qui est en place peut se retirer.
 */
internal class ScreenSlot<S : Any> {
    var current: S? = null
        private set

    fun arrive(surface: S) { current = surface }

    /** Faux si une autre surface a déjà pris la place : il n'y a alors rien à changer. */
    fun leave(surface: S): Boolean {
        if (current !== surface) return false
        current = null
        return true
    }
}
