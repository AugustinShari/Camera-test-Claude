package org.temoin.capture

import org.temoin.contrat.Journal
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
