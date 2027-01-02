package org.temoin.desktop

import java.io.IOException
import java.net.ServerSocket

/** Une porte libre, à partir de [from]. Tirée au hasard sans regarder, elle était parfois déjà prise (02/01/2027). */
internal fun freePort(from: Int): Int = (0 until 100).firstNotNullOf {
    val port = from + ((System.nanoTime() / 1000 + it * 37) % 900).toInt()
    try {
        ServerSocket(port).use { port }
    } catch (_: IOException) { // occupée : la suivante
        null
    }
}
