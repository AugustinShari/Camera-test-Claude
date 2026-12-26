package org.temoin.media

import java.io.File

/** Un morceau terminé : sa place dans la prise ([startUs], depuis la première image) et sa durée. */
class Piece(val file: File, val startUs: Long, val durationUs: Long)

enum class MuxProblem { STORAGE_FULL, PIECE_LOST }

/** Début de la prise : heure de la toute première image, la même pour la vidéo et pour sa copie légère. */
class Origin {
    private var us = -1L

    @Synchronized
    fun orStartAt(firstUs: Long): Long {
        if (us < 0) us = firstUs
        return us
    }
}
