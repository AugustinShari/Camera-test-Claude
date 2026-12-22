package org.temoin

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Filet de sécurité de l'envoi : tant qu'il reste des vidéos à mettre à l'abri, Android relance l'envoi environ tous les quarts d'heure
 * dès qu'il y a du réseau, même si l'app a été fermée, si le téléphone a redémarré, ou après les 6 h d'envoi continu qu'Android 15 autorise.
 */
class UploadJob : JobService() {
    private var scope: CoroutineScope? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (RecorderService.instance != null) return false // le service est là, il s'en occupe
        val outer = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
        outer.launch {
            val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            var empty = false
            try {
                val settings = Settings(this@UploadJob); val root = RecorderService.sessionsRoot(this@UploadJob)
                val up = Uploader(this@UploadJob, root, settings, work); up.start()
                // En même temps que l'envoi, jamais avant : chiffrer d'anciennes vidéos, ou une autorité d'horodatage lente à répondre, retiendrait la
                // fin de la prise sur le téléphone.
                val upkeep = work.launch {
                    runCatching { Upkeep.run(root, settings, Destination.configured(settings)) }; up.poke()
                    if (runCatching { Upkeep.stampMissing(root, settings.tsaUrl) }.getOrDefault(0) > 0) up.poke()
                }
                val cm = getSystemService(ConnectivityManager::class.java)
                var best = Int.MAX_VALUE; var moved = 0L; var progressAt = System.nanoTime()
                while (RecorderService.instance == null) {
                    val left = up.left(cm.isActiveNetworkMetered)
                    // Un seul gros fichier peut prendre plusieurs minutes : il avance, il ne faut pas l'abandonner (il repartirait de zéro).
                    val m = FileBody.moved.get()
                    if (left < best || m - moved > 500_000) { best = minOf(best, left); moved = m; progressAt = System.nanoTime() }
                    // Plus rien à envoyer sur ce réseau, ou destination éteinte : ne pas vider la batterie, on réessaiera au prochain passage.
                    if (!upkeep.isActive && (left == 0 || System.nanoTime() - progressAt > 90_000_000_000L)) break
                    delay(2_000)
                }
                up.stop(); up.updateCounts()
                empty = up.left() == 0 && !Upkeep.stampsWanted(root, settings.tsaUrl)
            } finally {
                work.cancel()
                jobFinished(params, false)
                if (empty && RecorderService.instance == null) cancel(this@UploadJob)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { scope?.cancel(); return false } // tâche périodique : elle reviendra

    companion object {
        private const val ID = 1
        fun schedule(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(ID) != null) return
            runCatching {
                js.schedule(JobInfo.Builder(ID, ComponentName(c, UploadJob::class.java)).setPeriodic(15 * 60_000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
            }
        }
        fun cancel(c: Context) = c.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}
