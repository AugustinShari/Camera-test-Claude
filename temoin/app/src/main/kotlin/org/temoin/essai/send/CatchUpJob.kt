package org.temoin.essai.send

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.temoin.contrat.Journal
import org.temoin.essai.TemoinApp

/**
 * Fait partir ce qui attend, Témoin fermé ou téléphone redémarré. Android ouvre l'application sans écran dès qu'il
 * y a du réseau ; [TemoinApp] reprend alors les prises coupées et l'envoi d'elle-même. Ce travail la garde seulement en vie.
 */
class CatchUpJob : JobService() {
    private var scope: CoroutineScope? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as TemoinApp
        app.diagnostics.note("rattrapage", "réveillé par Android, travail n° ${params.jobId}")
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = s
        s.launch {
            val done = app.takes.catchUp()
            app.diagnostics.note("rattrapage", if (done) "plus rien n'attend" else "la suite attend encore")
            jobFinished(params, false) // le travail régulier reviendra
            if (done && app.takes.nothingLeft()) cancelAll(app) // sauf si une prise vient de commencer
        }
        return true
    }

    /** Android reprend la main (dix minutes au plus par passage) : à refaire. */
    override fun onStopJob(params: JobParameters): Boolean {
        scope?.cancel()
        return true
    }

    companion object {
        private const val SOON = 1
        private const val REGULAR = 2
        private const val EVERY_MS = 15 * 60_000L

        /** Gardés par Android après un redémarrage : l'un dès le premier réseau, l'autre tous les quarts d'heure. */
        fun plan(context: Context, journal: Journal) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            for (id in listOf(SOON, REGULAR)) {
                if (scheduler.getPendingJob(id) != null) continue
                val job = JobInfo.Builder(id, ComponentName(context, CatchUpJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                if (id == REGULAR) job.setPeriodic(EVERY_MS)
                val planned = scheduler.schedule(job.build()) == JobScheduler.RESULT_SUCCESS
                if (!planned) journal.note("rattrapage", "travail n° $id refusé par Android")
            }
        }

        fun cancelAll(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            listOf(SOON, REGULAR).forEach(scheduler::cancel)
        }
    }
}
