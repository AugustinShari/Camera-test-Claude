package org.temoin.envoi

import org.temoin.contrat.Journal
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Ce que chaque ordinateur a confirmé avoir gardé d'une prise. Une ligne par confirmation, écrite aussitôt : après un
 * arrêt brutal, l'envoi reprend où il en était. Une ligne perdue ne coûte qu'un renvoi, que l'ordinateur reconnaît.
 */
class Receipts(take: File, private val computer: String, private val journal: Journal) {
    private val file = File(take, NAME)
    private val kept = HashSet<String>()

    init {
        for (line in lines(take)) if (line.startsWith("$computer\t")) kept += line.substringAfter('\t')
    }

    fun has(what: String) = what in kept

    fun add(what: String) {
        if (!kept.add(what)) return
        try {
            FileOutputStream(file, true).use { it.write("$computer\t$what\n".toByteArray()) }
        } catch (e: IOException) { // mémoire pleine : retenu tant que l'application tourne
            journal.note("envoi", "confirmation non notée", e)
        }
    }

    companion object {
        private const val NAME = "arrivees.txt"

        /** Tout est arrivé, liste finie comprise. */
        const val WHOLE = "tout"

        /** Cette prise est-elle en entier sur un ordinateur de la personne ? */
        fun whole(take: File): Boolean = lines(take).any { it.endsWith("\t$WHOLE") }

        private fun lines(take: File) = File(take, NAME).let { if (it.exists()) it.readLines() else emptyList() }
    }
}
