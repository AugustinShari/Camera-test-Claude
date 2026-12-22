package org.temoin

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class TemoinApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RecorderState.loadHidden(this); Triggers.refreshShortcut(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Enregistrement et envoi", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Indique qu'une vidéo est en cours d'enregistrement ou d'envoi"
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    companion object { const val CHANNEL = "recording" }
}
