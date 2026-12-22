package org.temoin

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService

/**
 * Relais de la tuile et du widget. Téléphone verrouillé, Android 14 et suivants n'ouvrent sans déverrouillage qu'une activité qui déclare
 * dès le manifeste pouvoir s'afficher là ; l'écran principal, lui, ne doit le pouvoir que pendant une prise (réglages et historique protégés).
 */
class QuickRecordActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(MainActivity.recordIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

/** Tuile des Réglages rapides « Filmer » : ouvre l'app, qui démarre l'enregistrement aussitôt (Q9A). */
class QuickRecordTile : TileService() {
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val i = Intent(this, QuickRecordActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+ : seule la variante PendingIntent est acceptée (l'autre fait planter l'app)
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(i)
        }
    }
}
