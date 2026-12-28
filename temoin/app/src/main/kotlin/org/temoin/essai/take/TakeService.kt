package org.temoin.essai.take

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.temoin.essai.MainActivity
import org.temoin.essai.R
import org.temoin.essai.TemoinApp
import org.temoin.essai.quick.QuickActivity

/**
 * Garde l'application et le processeur en marche pendant une prise, écran éteint compris, puis le temps que la fin de
 * la vidéo parte. Ne décide de rien.
 */
class TakeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val app get() = application as TemoinApp
    private var awake: PowerManager.WakeLock? = null

    /** Prises confiées à ce service et pas encore terminées. */
    private var serving = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val now = notification(R.string.notification_recording)
            ServiceCompat.startForeground(this, NOTIFICATION, now, types())
        } catch (e: Exception) { // application plus visible, autorisation retirée entre-temps
            app.takes.refused(e)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        keepAwake()
        serving++
        app.takes.begin()
        scope.launch {
            app.takes.state.first { !it.busy }
            if (--serving == 0 && app.sending.linked) show(R.string.notification_sending)
            app.sending.finish() // la fin de la vidéo doit encore partir
            stopSelf(startId) // sans effet si une nouvelle prise vient d'être demandée
        }
        return START_NOT_STICKY
    }

    private fun types(): Int {
        val sound = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val camera = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        return if (sound) camera or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else camera
    }

    /** Par tranches renouvelées : aucune limite de durée, et rien ne reste bloqué si l'application est tuée. */
    private fun keepAwake() {
        if (awake != null) return
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "temoin:prise")
        lock.setReferenceCounted(false)
        awake = lock
        scope.launch {
            while (true) {
                lock.acquire(40 * 60_000L)
                delay(30 * 60_000L)
            }
        }
    }

    private fun show(text: Int) =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(text))

    private fun notification(text: Int): Notification {
        val channel = NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val window = if (app.takes.quick) QuickActivity.show(this) else Intent(this, MainActivity::class.java)
        val open = PendingIntent.getActivity(this, 0, window, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(text))
            .setContentIntent(open)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onTaskRemoved(rootIntent: Intent?) =
        app.diagnostics.note("service", "application balayée, la prise continue")

    override fun onDestroy() {
        // Après une fin normale, ne pas toucher à la prise suivante, peut-être déjà demandée.
        if (serving > 0) app.takes.stop("service arrêté par Android")
        scope.cancel()
        awake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION = 1
        private const val CHANNEL = "prise"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, TakeService::class.java))
        }
    }
}
