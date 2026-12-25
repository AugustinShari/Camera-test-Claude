package org.temoin.essai.take

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.temoin.contrat.Journal
import org.temoin.contrat.Manifest
import org.temoin.essai.send.Sending
import org.temoin.media.Piece
import java.io.File
import java.io.IOException

/** Inscrit chaque morceau dès qu'il est terminé et le confie à l'envoi, sans jamais retenir l'encodeur. */
class Listing(
    scope: CoroutineScope, private val take: File, private val list: Manifest, private val sending: Sending,
    private val journal: Journal,
) {
    private val arrivals = Channel<Piece>(Channel.UNLIMITED)
    private val job = scope.launch(Dispatchers.IO) {
        var followed = false
        for (p in arrivals) {
            if (!inscribe(p)) continue
            if (!followed) sending.follow(take, list)
            followed = true
            sending.poke()
        }
        if (followed) list.finish()
        sending.poke()
    }

    private fun inscribe(p: Piece): Boolean = try {
        list.add(p.file, p.startUs, p.durationUs)
        true
    } catch (e: IOException) { // le morceau reste dans son dossier et dans la vidéo du téléphone
        journal.note("liste", "${p.file.name} non inscrit", e)
        false
    }

    fun add(p: Piece) { arrivals.trySend(p) }

    /** Plus aucun morceau ne viendra. Rend la main quand tous sont inscrits et la liste finie. */
    suspend fun close() {
        arrivals.close()
        job.join()
    }
}
