package org.temoin.essai.send

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import org.temoin.essai.MainActivity
import org.temoin.essai.R

/** « 2 vidéos ne sont plus sur votre ordinateur » : elles n'existent plus que sur ce téléphone. */
object MissingNotice {
    private const val CHANNEL = "ordinateur"
    private const val ID = 2

    fun show(context: Context, count: Int) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val name = context.getString(R.string.computer)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_DEFAULT))
        val window = Intent(context, MainActivity::class.java)
        val text = context.getString(R.string.missing_text)
        val notice = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.resources.getQuantityString(R.plurals.missing, count, count))
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(context, 0, window, PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
        manager.notify(ID, notice.build())
    }
}
