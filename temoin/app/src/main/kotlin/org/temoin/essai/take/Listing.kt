package org.temoin.essai.take

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.essai.send.Sending
import org.temoin.media.Piece

/**
 * Inscrit chaque morceau dès qu'il est terminé et le confie à l'envoi, sans jamais retenir l'encodeur. Un exemplaire
 * pour la vidéo, un pour sa copie légère. [onFirst] : le premier morceau est inscrit.
 */
class Listing(
    scope: CoroutineScope, private val list: Manifest, private val sending: Sending, private val journal: Journal,
    private val onFirst: () -> Unit = {},
) {
    private val arrivals = Channel<Piece>(Channel.UNLIMITED)
    private val job = scope.launch(Dispatchers.IO) {
        for (p in arrivals) {
            if (!inscribe(p)) continue
            if (list.pieces().size == 1) onFirst()
            sending.poke()
        }
        list.finish()
        sending.poke()
    }

    private fun inscribe(p: Piece): Boolean = try {
        list.add(p.file, p.startUs, p.durationUs)
        true
    } catch (e: Exception) { // la prise continue : le morceau reste dans son dossier et dans la vidéo du téléphone
        journal.note("liste", "${p.file.name} non inscrit", e)
        false
    }

    fun add(p: Piece) { arrivals.trySend(p) }

    /** Plus aucun morceau ne viendra. */
    fun end() { arrivals.close() }

    /** Comme [end], et rend la main quand tous sont inscrits et la liste finie. */
    suspend fun close() {
        end()
        job.join()
    }
}
