package org.temoin.essai.diagnostic

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import org.temoin.capture.Cameras
import org.temoin.capture.Facing
import org.temoin.essai.BuildConfig
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Ce que le téléphone dit de lui-même, sans rien de personnel. */
class PhoneFacts(private val context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val activity = context.getSystemService(ActivityManager::class.java)

    fun header(): List<String> = listOf(
        "Témoin ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), " +
            Build.DISPLAY,
        "économie de batterie ${power.isPowerSaveMode}, veille autorisée pour Témoin " +
            "${!power.isIgnoringBatteryOptimizations(context.packageName)}, " +
            "arrière-plan limité ${activity.isBackgroundRestricted}",
        Facing.entries.joinToString(" ; ") { "caméra ${camera(it)}" },
        health(),
    )

    private fun camera(facing: Facing): String = try {
        Cameras(context).find(facing)?.toString() ?: "$facing absente"
    } catch (e: Exception) { // service caméra occupé ou mort : le dire suffit
        "$facing illisible ($e)"
    }

    /** Relevé court, refait toutes les 10 s pendant une prise. */
    fun health(): String {
        val b = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val heat = (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val memory = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
        return "batterie $level %%, %.1f °C, chauffe %d, %d Mo libres, mémoire vive %d Mo, écran %s".format(
            Locale.ROOT, heat, power.currentThermalStatus, context.filesDir.usableSpace / 1_000_000,
            memory.availMem / 1_000_000, if (power.isInteractive) "allumé" else "éteint",
        )
    }

    /** Pourquoi l'application s'est arrêtée, d'après Android ; une seule fois par arrêt. */
    fun lastEnds(): List<String> {
        val prefs = context.getSharedPreferences("diagnostic", Context.MODE_PRIVATE)
        val known = prefs.getLong(LAST_END, 0)
        val ends = activity.getHistoricalProcessExitReasons(null, 0, 5).filter { it.timestamp > known }
        ends.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong(LAST_END, it).apply() }
        return ends.sortedBy { it.timestamp }.map(::describe)
    }

    /**
     * Témoin est-il tombé en panne depuis [since] ? Fermé par la personne, par Android en arrière-plan ou par une
     * batterie vide, non. Tué à l'écran ou en filmant parce que la mémoire manquait, oui.
     */
    fun fellSince(since: Long) = activity.getHistoricalProcessExitReasons(null, 0, 5).any {
        val used = it.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
        it.timestamp >= since && (it.reason in FALLS || it.reason == ApplicationExitInfo.REASON_LOW_MEMORY && used)
    }

    private fun describe(e: ApplicationExitInfo): String {
        val at = Instant.ofEpochMilli(e.timestamp).atZone(ZoneId.systemDefault()).toLocalDateTime()
        val why = REASONS[e.reason] ?: "raison ${e.reason}"
        val frozen = if (e.reason == ApplicationExitInfo.REASON_ANR) "\n" + trace(e) else ""
        return "arrêt du $at : $why, ${e.description ?: "sans précision"}, importance ${e.importance}, " +
            "${e.pss / 1000} Mo$frozen"
    }

    private fun trace(e: ApplicationExitInfo): String = try {
        e.traceInputStream?.bufferedReader()?.useLines { it.take(80).joinToString("\n") }.orEmpty()
    } catch (x: java.io.IOException) {
        "trace illisible ($x)"
    }

    private companion object {
        const val LAST_END = "dernier-arret"
        val FALLS = listOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR)
        val REASONS = mapOf(
            ApplicationExitInfo.REASON_ANR to "l'application ne répondait plus",
            ApplicationExitInfo.REASON_CRASH to "plantage",
            ApplicationExitInfo.REASON_CRASH_NATIVE to "plantage d'un composant d'Android dans l'application",
            ApplicationExitInfo.REASON_LOW_MEMORY to "mémoire insuffisante",
            ApplicationExitInfo.REASON_SIGNALED to "tuée par le système",
            ApplicationExitInfo.REASON_USER_REQUESTED to "arrêtée par la personne ou mise à jour",
            ApplicationExitInfo.REASON_USER_STOPPED to "utilisateur arrêté",
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to "trop de ressources utilisées",
            ApplicationExitInfo.REASON_PERMISSION_CHANGE to "autorisation modifiée",
            ApplicationExitInfo.REASON_EXIT_SELF to "fin normale",
            ApplicationExitInfo.REASON_PACKAGE_UPDATED to "nouvelle version installée",
            ApplicationExitInfo.REASON_OTHER to "décision d'Android",
        )
    }
}
