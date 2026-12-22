package org.temoin

import android.content.Context
import android.os.SystemClock

/**
 * Essais du code d'arrêt : cinq libres, puis une attente qui double, de 30 s à 5 min. Sans elle, un code à quatre chiffres se trouve
 * en essayant tout (clavier USB, service d'accessibilité). La prise continue pendant l'attente : bloquer ne profite jamais à celui qui essaie.
 * Le nombre d'essais est gardé quand l'app est fermée, sinon la fermer suffirait pour recommencer.
 */
object CodeGuard {
    private const val FREE = 5
    private var until = 0L
    private var loaded = false

    private fun prefs(c: Context) = c.getSharedPreferences("essais", Context.MODE_PRIVATE)
    internal fun pause(failures: Int): Long = if (failures < FREE) 0 else (30_000L shl (failures - FREE).coerceAtMost(4)).coerceAtMost(300_000)

    /** Secondes à attendre avant le prochain essai ; 0 : essai permis. */
    @Synchronized
    fun waitS(c: Context, now: Long = SystemClock.elapsedRealtime()): Long {
        if (!loaded) { loaded = true; until = now + pause(prefs(c).getInt("n", 0)) }
        return maxOf(0, (until - now + 999) / 1000)
    }
    @Synchronized
    fun failed(c: Context, now: Long = SystemClock.elapsedRealtime()) {
        val n = prefs(c).getInt("n", 0) + 1; loaded = true; until = now + pause(n)
        prefs(c).edit().putInt("n", n).commit() // écrit tout de suite : l'app peut être fermée aussitôt après
    }
    /** Vrai code d'arrêt saisi. Le code de contrainte, lui, ne remet rien à zéro : il permettrait de reprendre les essais sans fin. */
    @Synchronized
    fun succeeded(c: Context) { loaded = true; until = 0; if (prefs(c).contains("n")) prefs(c).edit().remove("n").apply() }

    /** Contrôle un code saisi : [check] renvoie null s'il est accepté, sinon le message à afficher. */
    fun attempt(c: Context, pin: String, check: (String) -> String?): String? {
        val w = waitS(c); if (w > 0) return "Trop d'essais. Réessayez dans ${if (w >= 60) "${(w + 59) / 60} min" else "$w s"}."
        val real = pin == Settings(c).stopPin
        val refused = check(pin)
        if (refused != null) failed(c) else if (real) succeeded(c)
        return refused
    }

    /** Pour les essais : comme si l'app venait d'être fermée. */
    @Synchronized internal fun forget() { loaded = false; until = 0 }
}
