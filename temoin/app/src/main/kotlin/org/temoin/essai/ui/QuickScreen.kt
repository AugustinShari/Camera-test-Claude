package org.temoin.essai.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R
import org.temoin.essai.quick.Quick

/**
 * [tile] null : ce téléphone ne sait pas le proposer. [samsung] : dire le chemin exact de ses réglages. [awake] :
 * ouvre le réglage qui garde ses autorisations à une application jamais ouverte ; null si c'est fait.
 */
class QuickActions(
    val tile: (() -> Unit)? = null,
    val icon: (Boolean) -> Unit = {},
    val phone: () -> Unit = {},
    val samsung: Boolean = false,
    val awake: (() -> Unit)? = null,
)

/** « Bouton rapide » : filmer en un geste, par le volet rapide ou par une touche du téléphone. */
@Composable
fun QuickScreen(quick: Quick, actions: QuickActions, onBack: () -> Unit) = Column(
    Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding().verticalScroll(rememberScrollState()),
) {
    val wide = Modifier.fillMaxWidth()
    ScreenTitle(stringResource(R.string.quick), onBack)
    actions.awake?.let {
        Panel {
            Title(R.string.quick_awake)
            Text(stringResource(R.string.quick_awake_text), fontSize = 16.sp)
            SecondButton(stringResource(R.string.quick_awake_open), wide, it)
        }
    }
    Panel {
        Title(R.string.quick_tile)
        if (quick.tile) Ready(R.string.quick_tile_ready)
        val text = when {
            quick.tile -> R.string.quick_tile_first // Android l'ajoute en dernier
            actions.tile != null -> R.string.quick_tile_text
            else -> R.string.quick_tile_by_hand
        }
        Text(stringResource(text), fontSize = 16.sp)
        if (!quick.tile) actions.tile?.let { SecondButton(stringResource(R.string.quick_tile_add), wide, it) }
    }
    Panel {
        Title(R.string.quick_key)
        if (!quick.icon) {
            Text(stringResource(R.string.quick_key_text), fontSize = 16.sp)
            SecondButton(stringResource(R.string.quick_icon_add), wide) { actions.icon(true) }
            return@Panel
        }
        Ready(R.string.quick_icon_ready)
        Text(stringResource(if (actions.samsung) R.string.quick_key_samsung else R.string.quick_key_other),
            fontSize = 16.sp)
        SecondButton(stringResource(R.string.quick_phone), wide, actions.phone)
        SecondButton(stringResource(R.string.quick_icon_remove), wide) { actions.icon(false) }
    }
}

@Composable
private fun Title(@StringRes text: Int) =
    Text(stringResource(text), fontSize = 19.sp, fontWeight = FontWeight.Bold)

/** C'est fait. */
@Composable
fun Ready(@StringRes text: Int) =
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Shield, null, Modifier.size(22.dp), Colors.Good)
        Text(stringResource(text), color = Colors.Good, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    }
