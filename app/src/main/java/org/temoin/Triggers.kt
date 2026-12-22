package org.temoin

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build

/**
 * Déclencheurs : l'app demande elle-même à Android d'ajouter le bouton, la tuile ou le raccourci.
 * L'utilisateur n'a qu'à accepter la fenêtre du système, sans chercher dans les menus.
 */
object Triggers {
    fun canPinWidget(c: Context) = AppWidgetManager.getInstance(c).isRequestPinAppWidgetSupported
    fun pinWidget(c: Context): Boolean =
        canPinWidget(c) && AppWidgetManager.getInstance(c).requestPinAppWidget(ComponentName(c, RecordWidget::class.java), null, null)

    fun canPinShortcut(c: Context) = c.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true
    fun pinShortcut(c: Context): Boolean {
        val sm = c.getSystemService(ShortcutManager::class.java) ?: return false
        return canPinShortcut(c) && sm.requestPinShortcut(shortcut(c), null)
    }
    private const val SHORTCUT = "filmer-ecran-accueil"
    private fun shortcut(c: Context) = ShortcutInfo.Builder(c, SHORTCUT)
        .setShortLabel("Filmer").setLongLabel("Filmer et mettre à l'abri")
        .setIcon(Icon.createWithResource(c, R.drawable.ic_rec))
        .setIntent(Intent(c, QuickRecordActivity::class.java).setAction(MainActivity.ACTION_RECORD)).build()

    /** Raccourci déjà posé sur l'écran d'accueil par une version plus ancienne : le faire passer par le relais, seul chemin qui lance encore une prise. */
    fun refreshShortcut(c: Context) { runCatching {
        val sm = c.getSystemService(ShortcutManager::class.java) ?: return
        val old = sm.pinnedShortcuts.firstOrNull { it.id == SHORTCUT } ?: return
        if (old.intent?.component?.className != QuickRecordActivity::class.java.name) sm.updateShortcuts(listOf(shortcut(c)))
    } }

    /** Android réveille l'app juste après sa mise à jour : le raccourci est ainsi prêt avant le prochain appui (voir TemoinApp). */
    class Updated : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = refreshShortcut(c) }

    val canAddTile get() = Build.VERSION.SDK_INT >= 33
    fun addTile(c: Context, onResult: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) { onResult(""); return }
        c.getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(c, QuickRecordTile::class.java), "Filmer", Icon.createWithResource(c, R.drawable.ic_rec), c.mainExecutor
        ) { code ->
            onResult(when (code) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Tuile « Filmer » ajoutée ✓"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "La tuile « Filmer » est déjà dans vos réglages rapides ✓"
                else -> "Tuile non ajoutée"
            })
        }
    }

    /** Bouton physique, selon la marque : seul l'utilisateur peut l'attribuer, on lui montre où. */
    fun hardwareTip(): String = when (Build.MANUFACTURER.lowercase()) {
        "samsung" -> "Réglages › Fonctions avancées › Touche latérale › Appuyer deux fois › Ouvrir une application › Témoin."
        "google" -> "Appui au dos : Paramètres › Système › Gestes › Appui rapide › Ouvrir une application › Témoin."
        "xiaomi", "redmi", "poco" -> "Paramètres › Paramètres supplémentaires › Raccourcis de gestes, puis choisissez Témoin si votre modèle le propose."
        else -> "Cherchez « gestes » ou « touche latérale » dans les paramètres du téléphone, et choisissez d'ouvrir Témoin si votre modèle le propose."
    }
}
