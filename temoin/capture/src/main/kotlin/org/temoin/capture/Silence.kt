package org.temoin.capture

/** Ce qui a été dit du son, dans une seule prise : la suivante doit pouvoir le redire. */
internal class Silence {
    private var said = false

    /**
     * Vrai : le son manque, à dire. Faux : il est revenu. Null : rien de neuf. Rien avant la première image ([filmed]),
     * l'écran ne saurait pas le montrer : ce sera dit juste après.
     */
    fun news(filmed: Boolean, silent: Boolean): Boolean? {
        val now = filmed && silent
        if (now == said) return null
        said = now
        return now
    }
}
