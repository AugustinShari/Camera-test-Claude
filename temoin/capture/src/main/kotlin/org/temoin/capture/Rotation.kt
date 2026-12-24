package org.temoin.capture

/** Sens de l'image. Tout est en degrés, dans le sens des aiguilles d'une montre. */
object Rotation {
    /**
     * Rotation à inscrire dans la vidéo pour qu'elle se lise à l'endroit.
     * [sensor] : montage du capteur dans le téléphone. [device] : façon dont le téléphone est tenu (0 = droit).
     */
    fun forVideo(sensor: Int, device: Int, front: Boolean): Int =
        Math.floorMod(sensor + if (front) -device else device, 360)

    /** Sens de l'image par rapport à l'écran, lui-même tourné de [quarterTurns]. */
    fun forScreen(sensor: Int, quarterTurns: Int, front: Boolean): Int =
        forVideo(sensor, ofDisplay(quarterTurns), front)

    /**
     * Façon dont le téléphone est tenu, au quart de tour près. [degrees] vient du capteur de mouvement, négatif quand
     * le téléphone est à plat : on garde alors [previous]. Il faut dépasser nettement la diagonale pour changer d'avis.
     */
    fun snap(degrees: Int, previous: Int): Int {
        if (degrees < 0) return previous
        val away = Math.floorMod(degrees - previous + 180, 360) - 180
        return if (kotlin.math.abs(away) < 60) previous else (degrees + 45) / 90 * 90 % 360
    }

    /** Même chose d'après le sens de l'écran, compté en quarts de tour dans l'autre sens. */
    fun ofDisplay(quarterTurns: Int): Int = Math.floorMod(-quarterTurns * 90, 360)
}
