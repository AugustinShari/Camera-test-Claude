package org.temoin.essai.quick

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.temoin.contrat.Journal
import org.temoin.essai.R

/** Les boutons rapides posés par la personne. [tile] : dans le volet rapide. [icon] : l'icône « Filmer » existe. */
data class Quick(val tile: Boolean = false, val icon: Boolean = false)

/** Pose et retire les boutons rapides. L'icône n'existe que si on la demande : deux icônes sans raison troublent. */
class QuickButtons(private val context: Context, private val journal: Journal) {
    private val saved = context.getSharedPreferences("bouton-rapide", Context.MODE_PRIVATE)
    private val door = ComponentName(context, ICON)
    private val flow = MutableStateFlow(Quick(saved.getBoolean(TILE, false), iconThere()))
    val state: StateFlow<Quick> = flow.asStateFlow()

    private fun iconThere() = context.packageManager.getComponentEnabledSetting(door) ==
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun tile(there: Boolean) {
        saved.edit().putBoolean(TILE, there).apply()
        journal.note("bouton rapide", "tuile présente : $there")
        flow.value = flow.value.copy(tile = there)
    }

    /** Android demande lui-même à la personne si elle veut la tuile. */
    @RequiresApi(33)
    fun askTile() = context.getSystemService(StatusBarManager::class.java).requestAddTileService(
        ComponentName(context, QuickTile::class.java), context.getString(R.string.film),
        Icon.createWithResource(context, R.drawable.ic_quick), context.mainExecutor,
    ) { answer ->
        journal.note("bouton rapide", "tuile demandée, réponse $answer")
        if (answer in TILE_THERE) tile(true)
    }

    fun icon(there: Boolean) {
        val state = if (there) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        context.packageManager.setComponentEnabledSetting(door, state, PackageManager.DONT_KILL_APP)
        journal.note("bouton rapide", "icône « Filmer » présente : $there")
        flow.value = flow.value.copy(icon = there)
    }

    companion object {
        /** L'autre nom de [QuickActivity], dans le manifeste. */
        const val ICON = "org.temoin.essai.Filmer"
        val canAskTile get() = Build.VERSION.SDK_INT >= 33
        private const val TILE = "tuile"
        private val TILE_THERE = if (Build.VERSION.SDK_INT < 33) emptyList() else listOf(
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED,
        )
    }
}
