package org.temoin.envoi

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.temoin.contrat.Journal

/**
 * Par où joindre l'ordinateur. L'adresse qui marchait sert d'abord ; si elle se tait, ou si le téléphone a changé de
 * réseau, toutes sont essayées presque en même temps et la première qui répond est gardée.
 */
internal class Route(
    private val bases: List<String>,
    private val journal: Journal,
    /** Demande sans conséquence, qui prouve que c'est bien notre ordinateur. */
    private val ask: suspend (String) -> Answer,
) {
    @Volatile private var good: Int? = null
    private var turn = 0

    /** Autre réseau : l'adresse qui marchait peut y être celle d'un inconnu, qui laisserait attendre. */
    fun doubt() { good = null }

    suspend fun on(request: suspend (String) -> Answer): Answer {
        good?.let { i ->
            val a = request(bases[i])
            if (!a.elsewhere) return a
            good = null
            if (bases.size == 1) return a
        }
        if (bases.isEmpty()) return Answer.Silent("aucune adresse utilisable")
        val began = System.nanoTime()
        val answers = race()
        val i = answers.indexOfFirst { it != null && !it.elsewhere }
        if (i >= 0) {
            journal.note("envoi", "ordinateur joint en ${(System.nanoTime() - began) / 1_000_000} ms, " +
                "adresse ${i + 1} sur ${bases.size}")
            return request(bases[i]).also { if (!it.elsewhere) good = i }
        }
        val slow = answers.indices.filter { answers[it] == null }
        if (slow.isEmpty()) return answers.firstOrNull { it == Answer.Stranger } ?: answers.first()!!
        // Réseau très lent, personne n'a eu le temps de répondre : tenter quand même, une adresse à chaque essai.
        val pick = slow[turn++ % slow.size]
        return request(bases[pick]).also { if (!it.elsewhere) good = pick }
    }

    /** Réponse de chaque adresse ; null pour celles qui n'ont pas répondu à temps. S'arrête à la première bonne. */
    private suspend fun race(): List<Answer?> = coroutineScope {
        val answers = arrayOfNulls<Answer>(bases.size)
        val arrivals = Channel<Pair<Int, Answer>>(bases.size)
        val tries = bases.mapIndexed { i, base ->
            launch {
                delay(i * STAGGER_MS) // celle de Tailscale, valable partout, a un peu d'avance
                arrivals.send(i to ask(base))
            }
        }
        withTimeoutOrNull(RACE_MS) {
            repeat(bases.size) {
                val (i, a) = arrivals.receive()
                answers[i] = a
                if (!a.elsewhere) return@withTimeoutOrNull
            }
        }
        tries.forEach { it.cancel() }
        answers.toList()
    }

    private companion object {
        const val STAGGER_MS = 250L
        const val RACE_MS = 6_000L
    }
}
