package org.temoin.essai.ui

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R
import org.temoin.essai.first.Page

/** Un bouton : ce qu'il dit, ce qu'il fait. */
class Offer(@StringRes val text: Int, val go: () -> Unit)

/** Les boutons d'une page. [later] : passer sans rien faire. */
class Offers(val main: Offer? = null, val second: Offer? = null, val later: Offer? = null)

/**
 * Une page du premier lancement, d'après la maquette. Les boutons restent toujours visibles : le texte défile au-dessus
 * d'eux si l'écran est petit ou l'écriture agrandie.
 */
@Composable
fun WelcomePage(
    page: Page, @StringRes title: Int, @StringRes text: Int, offers: Offers, picture: @Composable () -> Unit,
    more: @Composable ColumnScope.() -> Unit = {},
) {
    val back = Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding()
    if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        Row(back.padding(horizontal = 24.dp, vertical = 16.dp), Arrangement.spacedBy(24.dp)) {
            Box(Modifier.width(260.dp).fillMaxHeight(), Alignment.Center) { picture() }
            Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                    Words(page, title, text, more)
                }
                Buttons(offers)
            }
        }
    } else {
        Column(back.padding(start = 24.dp, end = 24.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
                Box(Modifier.fillMaxWidth().height(290.dp), Alignment.Center) { picture() }
                Words(page, title, text, more)
            }
            Buttons(offers)
        }
    }
}

@Composable
private fun ColumnScope.Words(page: Page, title: Int, text: Int, more: @Composable ColumnScope.() -> Unit) {
    Text(stringResource(R.string.welcome_page, page.ordinal + 1, Page.entries.size),
        color = Colors.Mute, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    val live = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }
    Text(stringResource(title), live, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold)
    Text(stringResource(text), fontSize = 18.sp, lineHeight = 25.sp)
    more()
}

@Composable
private fun Buttons(offers: Offers) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    offers.main?.let { MainButton(stringResource(it.text), Modifier.fillMaxWidth(), it.go) }
    offers.second?.let { SecondButton(stringResource(it.text), Modifier.fillMaxWidth(), it.go) }
    offers.later?.let {
        TextButton(it.go, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(it.text), color = Colors.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, textDecoration = TextDecoration.Underline)
        }
    }
}

/** Le logo : un rond rouge sur fond sombre. */
@Composable
fun Logo() = Box(Modifier.size(168.dp).background(Colors.Panel, RoundedCornerShape(44.dp)), Alignment.Center) {
    Box(Modifier.size(84.dp).background(Colors.Record, CircleShape))
}

/** Un grand rond de couleur et son signe : le résultat se voit avant de se lire. */
@Composable
fun Seal(icon: ImageVector, back: Color, front: Color) =
    Box(Modifier.size(168.dp).background(back, CircleShape), Alignment.Center) {
        Icon(icon, null, Modifier.size(96.dp), front)
    }

/** L'ordinateur, et le téléphone qui vise son carré. */
@Composable
fun ComputerPicture() = Box(Modifier.size(230.dp, 170.dp)) {
    Icon(Icons.Computer, null, Modifier.fillMaxSize(), Colors.Text)
    Icon(Icons.Aim, null, Modifier.fillMaxSize(), Colors.Record)
}

@Composable
fun FiveSeconds() = Box(Modifier.size(168.dp).border(6.dp, Colors.Text, CircleShape), Alignment.Center) {
    Text(stringResource(R.string.trial_seconds), fontSize = 56.sp, fontWeight = FontWeight.Bold)
}

/** Le volet rapide, et « Filmer » dedans. */
@Composable
fun TilesPicture() = Column(
    Modifier.width(250.dp).background(Colors.Panel, RoundedCornerShape(28.dp)).padding(16.dp),
    Arrangement.spacedBy(14.dp),
) {
    repeat(2) { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(3) { column ->
                val film = row == 0 && column == 1
                Box(Modifier.weight(1f).height(62.dp).background(if (film) Colors.Text else Colors.Tile, CircleShape),
                    Alignment.Center) {
                    if (film) Box(Modifier.size(28.dp).background(Colors.Record, CircleShape))
                }
            }
        }
    }
}
