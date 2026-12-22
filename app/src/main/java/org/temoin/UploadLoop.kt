package org.temoin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Moteur d'envoi d'UNE destination, sans aucune dépendance Android : c'est exactement ce code qui est éprouvé sur le
 * banc d'essai réseau (téléphone en 4G, ordinateur derrière une box, coupures, pertes…).
 *
 * Tout fichier est réessayé jusqu'à confirmation du serveur ; un marqueur « .ok-<destination> » note chaque envoi
 * confirmé, si bien que tout reprend après une coupure, un plantage ou un redémarrage.
 */
class UploadLoop(private val root: File, private val env: Env) {
    interface Env {
        fun destination(id: String): Destination?
        fun metered(): Boolean
        val fullOnMobile: Boolean
        /** Chiffrement actif : seuls les fichiers déjà chiffrés (.age) peuvent partir. */
        val encrypt: Boolean
        /** Prise en cours d'enregistrement. */
        fun live(): String?
        /** Fichier confirmé par la destination. */
        fun sent(f: File, d: Destination)
        /** Message pour l'utilisateur, ou null quand tout va bien. */
        fun message(d: Destination, text: String?)
        /** Conseil ajouté quand l'envoi échoue (ex. ouvrir Tailscale). */
        fun hint(d: Destination): String = ""
    }

    /**
     * Deux voies en parallèle : les petits fichiers (version légère, manifestes) n'attendent jamais derrière un gros morceau HD.
     * C'est la version légère qui sauve l'essentiel si le téléphone est arraché : chaque seconde gagnée compte.
     */
    suspend fun run(id: String, wake: ReceiveChannel<Unit>) = coroutineScope {
        val wakes = List(2) { Channel<Unit>(Channel.CONFLATED) }
        val notes = arrayOfNulls<String>(2)
        val pump = launch { for (u in wake) wakes.forEach { it.trySend(Unit) } }
        fun say(lane: Int, d: Destination, text: String?) = synchronized(notes) { notes[lane] = text; env.message(d, notes.filterNotNull().distinct().joinToString("\n").ifEmpty { null }) }
        List(2) { i -> launch { lane(id, wakes[i], big = i == 1) { d, t -> say(i, d, t) } } }.joinAll()
        pump.cancel()
    }

    private suspend fun lane(id: String, wake: ReceiveChannel<Unit>, big: Boolean, say: (Destination, String?) -> Unit) {
        var backoff = MIN_BACKOFF
        // Fichiers refusés définitivement par le serveur : mis de côté (1 min → 1 h) sans bloquer les autres.
        val skip = HashMap<String, Pair<Long, Long>>()
        while (currentCoroutineContext().isActive) {
            // Relire la configuration à chaque tour : adresse, mot de passe ou certificat approuvé ont pu changer.
            val d = env.destination(id) ?: return
            val now = System.currentTimeMillis()
            val pending = UploadPlan.pending(root, id, env.metered(), env.fullOnMobile, env.encrypt, env.live(), d.assembles)
                .filter { UploadPlan.big(root, it) == big && (skip[it.path]?.first ?: 0L) <= now }
            if (pending.isEmpty()) { say(d, null); withTimeoutOrNull(5_000) { wake.receive() }; continue }
            var networkError: Throwable? = null
            var skipped: String? = null
            for (f in pending.take(5)) { // on refait le plan souvent : un nouveau segment léger passe devant
                try {
                    val rel = f.relativeTo(root).invariantSeparatorsPath
                    d.ensureDir("${WebDavClient.ROOT}/${rel.substringBeforeLast('/')}")
                    if (d.assembles && UploadPlan.isComplete(root, f)) continue // l'ordinateur vient d'annoncer qu'il assemble lui-même
                    val before = UploadPlan.stamp(f) // le manifeste peut être réécrit pendant l'envoi
                    d.put("${WebDavClient.ROOT}/$rel", f)
                    UploadPlan.markDone(f, id, before)
                    skip.remove(f.path)
                    env.sent(f, d)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpException) {
                    if (!e.permanent) { networkError = e; break }
                    val delayMs = ((skip[f.path]?.second ?: 30_000L) * 2).coerceAtMost(3_600_000L)
                    skip[f.path] = (now + delayMs) to delayMs
                    skipped = "${d.label} : ${f.name} refusé par le serveur (HTTP ${e.code}) ; nouvel essai dans ${delayMs / 60_000} min, les autres fichiers continuent."
                } catch (e: Throwable) { // réseau, ou même OutOfMemoryError : jamais de plantage de toute la file
                    networkError = e; break
                }
            }
            if (networkError == null) {
                backoff = MIN_BACKOFF
                say(d, skipped)
            } else {
                say(d, "${d.label} : envoi en attente (${networkError.message ?: networkError.javaClass.simpleName}).${env.hint(d)} Nouvel essai automatique.")
                // Réveillé (nouveau morceau, réseau revenu) : on réessaie tout de suite, sans allonger l'attente.
                val woken = withTimeoutOrNull(backoff) { wake.receive() } != null
                backoff = if (woken) MIN_BACKOFF else (backoff * 2).coerceAtMost(MAX_BACKOFF)
            }
        }
    }

    private companion object { const val MIN_BACKOFF = 1_000L; const val MAX_BACKOFF = 30_000L }
}
