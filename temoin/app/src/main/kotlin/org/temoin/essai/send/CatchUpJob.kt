package org.temoin.essai.send

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.PersistableBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.temoin.contrat.Journal
import org.temoin.essai.TemoinApp

/**
 * Fait partir ce qui attend, Témoin fermé ou téléphone redémarré. N'existe que s'il reste une vidéo à envoyer : sinon
 * Témoin ne tourne pas et ne communique pas. Android ouvre l'application sans écran dès qu'il y a du réseau ;
 * [TemoinApp] reprend alors les prises coupées et l'envoi d'elle-même. Ce travail la garde seulement en vie.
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
            jobFinished(params, false) // le travail régulier reviendra, s'il reste quelque chose
            app.takes.planCatchUp()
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
        private const val WIFI = "wifi"

        /**
         * Du Wi-Fi, même à travers Tailscale : « non compté » ne suffirait pas, car un VPN peut se dire compté quel que
         * soit le réseau qui le porte. Un Wi-Fi partagé par un autre téléphone est écarté ensuite, à l'envoi.
         */
        private val WIFI_NETWORK = NetworkRequest.Builder().clearCapabilities()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        const val OFTEN_MS = 15 * 60_000L
        const val RARELY_MS = 60 * 60_000L

        /** Une prise commence : à la première coupure passée, la suite partira dès le premier réseau. */
        fun planForTake(context: Context, journal: Journal) {
            plan(context, journal, SOON, 0, wifi = false)
            plan(context, journal, REGULAR, OFTEN_MS, wifi = false)
        }

        /** Copie légère arrivée en 4G : la haute qualité partira au retour du Wi-Fi, Témoin fermé compris. */
        fun planForWifi(context: Context, journal: Journal) = plan(context, journal, SOON, 0, wifi = true)

        /** Il reste quelque chose : seulement le travail régulier. L'autre reviendrait en boucle. */
        fun planAgain(context: Context, journal: Journal, everyMs: Long, wifi: Boolean) =
            plan(context, journal, REGULAR, everyMs, wifi)

        /** Gardé par Android après un redémarrage. */
        private fun plan(context: Context, journal: Journal, id: Int, everyMs: Long, wifi: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val known = scheduler.getPendingJob(id)
            val every = if (known?.isPeriodic == true) known.intervalMillis else 0
            if (known != null && every == everyMs && known.extras.getBoolean(WIFI) == wifi) return
            val job = JobInfo.Builder(id, ComponentName(context, CatchUpJob::class.java))
                .setPersisted(true).setExtras(PersistableBundle().apply { putBoolean(WIFI, wifi) })
            if (wifi) job.setRequiredNetwork(WIFI_NETWORK) else job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            if (everyMs > 0) job.setPeriodic(everyMs)
            val planned = scheduler.schedule(job.build()) == JobScheduler.RESULT_SUCCESS
            val moment = "${everyMs / 60_000} min${if (wifi) ", en Wi-Fi" else ""}"
            journal.note("rattrapage", "réveil n° $id, $moment : ${if (planned) "prévu" else "refusé"}")
        }

        fun cancelAll(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            listOf(SOON, REGULAR).forEach(scheduler::cancel)
        }
    }
}
