package org.temoin

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Alerte aux proches (Q11D) : ouvre l'app SMS avec le message et la position déjà remplis ;
 * un appui sur « Envoyer » suffit. (L'envoi totalement automatique exigerait la permission SMS,
 * réservée par Google Play aux apps de messagerie.)
 */
object Alert {
    fun hasLocationPermission(c: Context) =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun lastLocation(c: Context): Location? {
        if (!hasLocationPermission(c)) return null
        val lm = c.getSystemService(LocationManager::class.java)
        return lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }

    fun message(c: Context, s: Settings): String {
        val loc = lastLocation(c)
        val pos = loc?.let {
            val lat = String.format(Locale.ROOT, "%.5f", it.latitude); val lon = String.format(Locale.ROOT, "%.5f", it.longitude)
            "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=18/$lat/$lon (précision ${it.accuracy.toInt()} m)"
        } ?: "position indisponible"
        return "${s.alertMessage} $pos"
    }

    fun open(c: Context, s: Settings): Boolean {
        val numbers = s.alertNumbers.split(',', ';', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (numbers.isEmpty()) return false
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + numbers.joinToString(";")))
            .putExtra("sms_body", message(c, s)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { c.startActivity(i) }.isSuccess
    }
}
