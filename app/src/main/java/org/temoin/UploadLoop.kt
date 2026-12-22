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
import java.io.IOException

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

    private fun later(last: HashMap<String, Pair<Long, Long>>, f: File, now: Long) {
        val delay = ((last[f.path]?.second ?: 7_500L) * 2).coerceAtMost(300_000L); last[f.path] = (now + delay) to delay
    }

    private suspend fun lane(id: String, wake: ReceiveChannel<Unit>, big: Boolean, say: (Destination, String?) -> Unit) {
        var backoff = MIN_BACKOFF
        var failingSince = 0L
        // Fichiers refusés définitivement par le serveur : mis de côté (1 min → 1 h) sans bloquer les autres.
        val skip = HashMap<String, Pair<Long, Long>>()
        // Fichiers qui viennent d'échouer (coupure, erreur du serveur) : ils laissent passer les autres un moment (15 s → 5 min). Sinon, un
        // manifeste trop gros pour un réseau très lent, ou que le serveur refuse, bloquerait toute la version légère derrière lui.
        val last = HashMap<String, Pair<Long, Long>>()
        val streak = HashSet<String>() // échecs depuis le dernier envoi réussi
        val retried = HashSet<String>() // déjà remis à leur place après une coupure : un nouvel échec vient d'eux, plus du réseau
        var rate = 0.0 // débit des derniers gros envois, en octets par seconde
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        var refused: String? = null // dernier refus, affiché tant qu'un fichier est de côté
        while (currentCoroutineContext().isActive) {
            // Relire la configuration à chaque tour : adresse, mot de passe ou certificat approuvé ont pu changer.
            val d = env.destination(id) ?: return
            val now = System.currentTimeMillis()
            val memoryFull = if (UploadPlan.saveMarks()) null else FULL_PHONE
            // Pendant une prise, les fichiers complets des précédentes (plusieurs Go) attendent : leurs morceaux font déjà foi, et la prise en cours est en danger.
            // Un gros morceau d'une ancienne prise ne part que si le réseau l'avale en 2 s : sinon ceux de la prise en cours attendraient derrière lui.
            val live = env.live(); val current = live?.let { File(root, it).path + File.separator }
            val plan = UploadPlan.pending(root, id, env.metered(), env.fullOnMobile, env.encrypt, live, d.assembles, big, 50 + skip.size + last.size)
                .filter { UploadPlan.big(root, it) == big && (current == null || !UploadPlan.isComplete(root, it) && (!big || it.path.startsWith(current) || it.length() <= rate * 2)) }
            if (plan.isEmpty()) { skip.clear(); last.clear(); retried.clear() }
            val pending = plan.filter { (skip[it.path]?.first ?: 0L) <= now }.sortedBy { (last[it.path]?.first ?: 0L) > now }
            if (pending.isEmpty()) { say(d, memoryFull ?: refused.takeIf { plan.isNotEmpty() }); withTimeoutOrNull(5_000) { wake.receive() }; continue }
            var networkError: Throwable? = null
            var skipped: String? = null
            for (f in pending.take(5)) { // on refait le plan souvent : un nouveau segment léger passe devant
                try {
                    val rel = f.relativeTo(root).invariantSeparatorsPath
                    d.ensureDir("${WebDavClient.ROOT}/${rel.substringBeforeLast('/')}")
                    if (d.assembles && UploadPlan.isComplete(root, f)) continue // l'ordinateur vient d'annoncer qu'il assemble lui-même
                    val before = UploadPlan.stamp(f) // le manifeste peut être réécrit pendant l'envoi
                    val whole = UploadPlan.isComplete(root, f); val t0 = System.nanoTime(); val size = f.length()
                    // Abandonné aussi quand cette file s'arrête : une autre prend le relais, le fichier partirait deux fois.
                    FileBody.counted { d.put("${WebDavClient.ROOT}/$rel", f) { job?.isActive == false || whole && env.live() != null } }
                    if (env.destination(id) !== d) break // destination changée pendant l'envoi : c'est l'ancienne qui a reçu ce fichier
                    UploadPlan.markDone(f, id, before)
                    if (big) (size * 1e9 / (System.nanoTime() - t0 + 1)).let { rate = if (rate == 0.0) it else (rate + it) / 2 }
                    skip.remove(f.path); last.remove(f.path)
                    env.sent(f, d)
                    // Plusieurs fichiers différents avaient échoué de suite : c'était le réseau, pas eux. Reprendre l'ordre normal, la prise en cours d'abord.
                    retried -= f.path; val outage = streak.size > 1
                    if (outage) { last.keys.removeAll(streak); retried += streak }
                    streak.clear(); if (outage) break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Yielded) {
                    break // une prise commence : ses morceaux d'abord, ce fichier repartira ensuite
                } catch (e: HttpException) {
                    if (!e.permanent) { networkError = e; later(last, f, now); if (f.path !in retried) streak += f.path; break }
                    val delayMs = ((skip[f.path]?.second ?: 30_000L) * 2).coerceAtMost(3_600_000L)
                    skip[f.path] = (now + delayMs) to delayMs
                    skipped = "${d.label} : ${f.name} refusé (HTTP ${e.code}) ; nouvel essai dans ${delayMs / 60_000} min, les autres fichiers continuent."
                } catch (e: Throwable) { // réseau, ou même OutOfMemoryError : jamais de plantage de toute la file
                    networkError = e; later(last, f, now); if (f.path !in retried) streak += f.path; break
                }
            }
            if (networkError == null) {
                backoff = MIN_BACKOFF; failingSince = 0
                if (skipped != null) refused = skipped
                say(d, skipped ?: memoryFull ?: refused.takeIf { skip.isNotEmpty() })
            } else {
                if (failingSince == 0L) failingSince = now
                say(d, "${d.label} : ${explain(networkError)}${env.hint(d)} Rien n'est perdu, l'envoi reprendra tout seul.")
                // Réveillé (nouveau morceau, réseau revenu) : on réessaie tout de suite, sans allonger l'attente.
                val woken = withTimeoutOrNull(backoff) { wake.receive() } != null
                // Essais rapprochés pendant dix minutes (coupure passagère), puis plus espacés (ordinateur éteint) pour la batterie.
                val max = if (System.currentTimeMillis() - failingSince in 0..600_000) 5_000L else 30_000L
                backoff = if (woken) MIN_BACKOFF else (backoff * 2).coerceAtMost(max)
            }
        }
    }

    companion object {
        private const val MIN_BACKOFF = 1_000L
        private const val FULL_PHONE = "Mémoire du téléphone pleine : libérez de la place. Les vidéos déjà envoyées sont bien arrivées."

        /** Raison d'un échec, en mots simples. */
        fun explain(e: Throwable): String = when {
            e is HttpException && e.code == 401 -> "mot de passe refusé. Reliez à nouveau cet appareil."
            e is HttpException && e.code == 507 -> "disque plein. Faites de la place."
            e is HttpException && e.code in 300..399 -> "le serveur renvoie vers une autre page (HTTP ${e.code}) : rien n'est envoyé. Vérifiez son adresse."
            e is HttpException -> "le serveur répond par une erreur (HTTP ${e.code})."
            e is javax.net.ssl.SSLPeerUnverifiedException || generateSequence(e) { it.cause }.take(8).any { it is java.security.cert.CertificateException } -> "identité du serveur non reconnue, rien ne lui est envoyé."
            e is NotKeptException -> "le serveur répond, mais ne confirme pas avoir gardé la vidéo. Vérifiez son adresse et les droits du compte."
            e is java.net.UnknownHostException -> "pas de réseau, ou adresse introuvable."
            e is IOException -> "ne répond pas (éteint, ou réseau coupé)."
            else -> "envoi impossible (${e.message ?: e.javaClass.simpleName})."
        }
    }
}
