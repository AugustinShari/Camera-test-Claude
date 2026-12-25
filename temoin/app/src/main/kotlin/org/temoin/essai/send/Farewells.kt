package org.temoin.essai.send

import org.temoin.contrat.Journal
import java.io.File
import java.io.IOException

/** Vidéos supprimées du téléphone, le temps de le dire à l'ordinateur. Oubliées aussitôt après. */
class Farewells(private val file: File, private val journal: Journal) {
    @Synchronized
    fun add(takes: List<String>) = write((read() + takes).distinct())

    /** Annonce chacune ; celles que l'ordinateur n'a pas pu entendre attendent la prochaine ouverture. */
    suspend fun tell(say: suspend (String) -> Boolean) {
        val said = all().filter { say(it) }
        if (said.isNotEmpty()) forget(said)
    }

    @Synchronized private fun all() = read()
    @Synchronized private fun forget(takes: List<String>) = write(read() - takes.toSet())
    private fun read() = if (file.exists()) file.readLines().filter { it.isNotEmpty() } else emptyList()

    private fun write(takes: List<String>) {
        try {
            if (takes.isEmpty()) file.delete() else file.writeText(takes.joinToString("\n"))
        } catch (e: IOException) {
            journal.note("suppression", "annonce à l'ordinateur non notée", e)
        }
    }
}
