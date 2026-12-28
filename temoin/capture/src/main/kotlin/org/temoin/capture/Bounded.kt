package org.temoin.capture

import org.temoin.contrat.Journal
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/**
 * Appel à Android qui peut ne jamais revenir, quand le service du son, de la vidéo ou de la caméra est mort (vu sur
 * Android 11 : la prise ne se terminait jamais). Au-delà de [ms], on continue sans lui.
 */
internal fun bounded(journal: Journal, what: String, ms: Long = 2_000, block: () -> Unit) {
    val t = thread(isDaemon = true, name = "fermeture") {
        try {
            block()
        } catch (e: Exception) {
            journal.note("fermeture", what, e)
        }
    }
    t.join(ms)
    if (t.isAlive) journal.note("fermeture", "$what : Android ne répond plus, on continue sans l'attendre")
}

/**
 * Ce qu'Android ouvre, micro ou encodeur, peut aussi ne jamais revenir : null au-delà de [ms], ou en cas de refus.
 * Ouvert trop tard, il est refermé par [late], sinon le micro resterait pris.
 */
internal fun <T : Any> opened(journal: Journal, what: String, ms: Long, late: (T) -> Unit, open: () -> T?): T? {
    val answer = CompletableFuture<T?>()
    thread(isDaemon = true, name = "ouverture") {
        val made = try {
            open()
        } catch (e: Exception) {
            journal.note("ouverture", "$what refusé", e)
            null
        }
        if (!answer.complete(made) && made != null) bounded(journal, "$what, ouvert trop tard") { late(made) }
    }
    try {
        return answer.get(ms, TimeUnit.MILLISECONDS)
    } catch (_: TimeoutException) {
        journal.note("ouverture", "$what : Android ne répond pas, on continue sans lui")
        // Arrivé à l'instant même : le garder. Sinon, plus personne n'en veut.
        return if (answer.complete(null)) null else answer.get()
    }
}

/**
 * Fait [then] une fois [worker] fini, même plus tard, et rend la main au bout de [ms] au plus. Fermer un encodeur dont
 * la dernière image s'écrit encore fait planter Témoin (vu le 27/12/2026 sur un téléphone virtuel saturé).
 */
internal fun afterEnd(worker: Thread, journal: Journal, what: String, ms: Long = 1_000, then: () -> Unit) {
    worker.join(ms)
    if (!worker.isAlive) return then()
    journal.note("fermeture", "$what travaille encore : fermé dès que possible")
    thread(isDaemon = true, name = "fermeture après travail") {
        worker.join()
        then()
    }
}
