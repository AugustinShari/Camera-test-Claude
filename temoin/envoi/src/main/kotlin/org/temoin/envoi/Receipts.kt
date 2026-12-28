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
    fun hasAny(start: String) = kept.any { it.startsWith(start) }

    fun add(what: String) {
        if (!kept.add(what)) return
        try {
            FileOutputStream(file, true).use { it.write("$computer\t$what\n".toByteArray()) }
        } catch (e: IOException) { // mémoire pleine : retenu tant que l'application tourne
            journal.note("envoi", "confirmation non notée", e)
        }
    }

    /** L'ordinateur n'a plus cette prise : rien de ce qu'il avait confirmé ne compte encore. */
    fun forget() {
        kept.clear()
        if (!file.exists()) return
        val others = lines(file.parentFile!!).filterNot { it.startsWith("$computer\t") }
        try {
            FileOutputStream(file).use { out -> // jusqu'au disque : téléphone éteint, elles ne doivent pas revenir
                out.write(others.joinToString("") { "$it\n" }.toByteArray())
                out.fd.sync()
            }
        } catch (e: IOException) {
            journal.note("envoi", "anciennes confirmations non effacées", e)
        }
    }

    companion object {
        private const val NAME = "arrivees.txt"

        /** Tout est arrivé, liste finie comprise. */
        const val WHOLE = "tout"

        /** Toute la prise est arrivée, mais une partie seulement en copie légère. */
        const val LIGHT = "copie légère"

        /** [computer] a-t-il toute cette prise, au moins en copie légère ? Un ordinateur d'avant ne compte pas. */
        fun light(take: File, computer: String): Boolean = "$computer\t$LIGHT" in lines(take)

        /** La personne a demandé de la renvoyer, et ce n'est pas fini. */
        fun again(take: File): Boolean = File(take, Shipment.AGAIN).exists()

        /** [computer] a-t-il toute cette prise ? */
        fun whole(take: File, computer: String): Boolean = "$computer\t$WHOLE" in lines(take)

        /** Cette prise est-elle, ou a-t-elle été, en entier sur un ordinateur de la personne ? */
        fun whole(take: File): Boolean = lines(take).any { it.endsWith("\t$WHOLE") }

        private fun lines(take: File) = File(take, NAME).let { if (it.exists()) it.readLines() else emptyList() }
    }
}
