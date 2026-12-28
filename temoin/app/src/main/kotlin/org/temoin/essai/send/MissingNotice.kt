package org.temoin.essai.send

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import org.temoin.essai.MainActivity
import org.temoin.essai.R

/** « 2 vidéos ne sont plus sur votre ordinateur » : elles n'existent plus que sur ce téléphone. */
object MissingNotice {
    private const val CHANNEL = "ordinateur"
    private const val ID = 2
    private const val COUNT = "nombre"

    /** « Mes vidéos » vient d'être vu : les prochaines se compteront à partir de zéro. */
    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)

    /** [more] vidéos de plus. Une notification pas encore lue est remplacée par une seule, qui les compte toutes. */
    fun show(context: Context, more: Int) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val unread = manager.activeNotifications.firstOrNull { it.id == ID }?.notification?.extras?.getInt(COUNT) ?: 0
        val count = unread + more
        val name = context.getString(R.string.computer)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_DEFAULT))
        val window = Intent(context, MainActivity::class.java)
        val text = context.getString(R.string.missing_text)
        val notice = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.resources.getQuantityString(R.plurals.missing, count, count))
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(context, 0, window, PendingIntent.FLAG_IMMUTABLE))
            // Téléphone verrouillé, elle dirait à qui le tient que la preuve n'existe plus que là.
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setAutoCancel(true).addExtras(Bundle().apply { putInt(COUNT, count) })
        manager.notify(ID, notice.build())
    }
}
