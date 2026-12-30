package org.temoin.essai.quick

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import org.temoin.essai.TemoinApp

/**
 * « Filmer » dans le volet rapide. Android seul peut la toucher. Déclarée « active » dans le manifeste : Témoin n'est
 * pas réveillé chaque fois que la personne ouvre son volet, seulement quand elle touche « Filmer » (D14).
 */
class QuickTile : TileService() {
    private val app get() = application as TemoinApp

    @SuppressLint("StartActivityAndCollapseDeprecated") // la seule façon avant Android 14
    override fun onClick() {
        app.diagnostics.note("départ rapide", "tuile touchée, téléphone verrouillé : $isLocked")
        val open = QuickActivity.film(this)
        if (Build.VERSION.SDK_INT >= 34) {
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, open, flags))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(open)
        }
    }

    /**
     * Éteinte, comme un bouton : « Filmer » n'est pas un réglage que l'on laisserait allumé. Toujours répondre, même
     * sans rien de nouveau : le volet attend cette réponse, et tient Témoin ouvert tant qu'elle n'est pas venue.
     */
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onTileAdded() {
        app.quick.tile(true)
        requestListeningState(this, ComponentName(this, QuickTile::class.java)) // une fois, pour l'éteindre
    }

    override fun onTileRemoved() = app.quick.tile(false)
}
