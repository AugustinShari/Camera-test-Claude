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

    fun message(c: Context, s: Settings, fresh: Location? = null): String {
        val loc = fresh ?: lastLocation(c)
        val pos = loc?.let {
            val lat = String.format(Locale.ROOT, "%.5f", it.latitude); val lon = String.format(Locale.ROOT, "%.5f", it.longitude)
            val ageMin = (android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 60_000_000_000L
            val age = if (ageMin >= 2) ", relevée il y a $ageMin min" else ""
            "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=18/$lat/$lon (précision ${it.accuracy.toInt()} m$age)"
        } ?: "position indisponible"
        return "${s.alertMessage} $pos"
    }

    /** Demande une position FRAÎCHE (8 s au plus), sinon la dernière connue avec son âge, puis ouvre le SMS. */
    @SuppressLint("MissingPermission")
    fun openWithFreshLocation(c: Context, s: Settings) {
        if (!hasLocationPermission(c)) { open(c, s); return }
        val lm = c.getSystemService(LocationManager::class.java)
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (provider == null) { open(c, s); return }
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val cancel = android.os.CancellationSignal()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        handler.postDelayed({ if (done.compareAndSet(false, true)) { cancel.cancel(); open(c, s) } }, 8_000)
        runCatching {
            lm.getCurrentLocation(provider, cancel, c.mainExecutor) { loc -> if (done.compareAndSet(false, true)) open(c, s, loc) }
        }.onFailure { if (done.compareAndSet(false, true)) open(c, s) }
    }

    fun open(c: Context, s: Settings, fresh: Location? = null): Boolean {
        val numbers = s.alertNumbers.split(',', ';', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (numbers.isEmpty()) return false
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + numbers.joinToString(";")))
            .putExtra("sms_body", message(c, s, fresh)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { c.startActivity(i) }.isSuccess
    }
}
