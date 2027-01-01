package org.temoin.essai.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R

/** Couleurs de la maquette validée. Le rouge est réservé à l'enregistrement et aux alertes. */
object Colors {
    val Back = Color(0xFF0E1013)
    val Panel = Color(0xFF1B1F25)
    val Tile = Color(0xFF343A44)
    val Line = Color(0xFF6B7380)
    val Text = Color(0xFFF4F5F7)
    val Dark = Color(0xFF14171B)
    val Mute = Color(0xFFB4BBC6)
    val Record = Color(0xFFFF453A)
    val Good = Color(0xFF7BD88F)
    val OnGood = Color(0xFF08210F)
    val Wait = Color(0xFFFFC36B)
    val OnWait = Color(0xFF2B1A00)
    val Alert = Color(0xFFB3261E)
}

@Composable
fun TemoinTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Colors.Text, onPrimary = Colors.Dark, background = Colors.Back, onBackground = Colors.Text,
        surface = Colors.Back, onSurface = Colors.Text, error = Colors.Alert,
    ),
) { Surface(color = Colors.Back, contentColor = Colors.Text, content = content) }

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Button(
    onClick, modifier.heightIn(min = 52.dp),
    colors = ButtonDefaults.buttonColors(containerColor = Colors.Text, contentColor = Colors.Dark),
) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }

@Composable
fun SecondButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = OutlinedButton(
    onClick, modifier.heightIn(min = 52.dp), border = BorderStroke(1.5.dp, Colors.Line),
    contentPadding = PaddingValues(horizontal = 10.dp),
    colors = ButtonDefaults.outlinedButtonColors(contentColor = Colors.Text),
) { Text(text, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }

/** Titre d'un écran, avec le retour. */
@Composable
fun ScreenTitle(text: String, onBack: () -> Unit) = Row(
    Modifier.padding(start = 8.dp, top = 8.dp, end = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    IconButton(onBack, Modifier.size(48.dp)) { Icon(Icons.Back, stringResource(R.string.back), Modifier.size(28.dp)) }
    Text(text, Modifier.semantics { heading() }, fontSize = 26.sp, fontWeight = FontWeight.Bold)
}

enum class Tone(val back: Color, val front: Color, val icon: ImageVector) {
    GOOD(Colors.Good, Colors.OnGood, Icons.Shield),
    WAIT(Colors.Wait, Colors.OnWait, Icons.Clock),
    ALERT(Colors.Alert, Color.White, Icons.Warning),
    PLAIN(Colors.Back, Colors.Text, Icons.Film),
}

/** La phrase d'état : une couleur, un signe et des mots, lisibles en plein soleil. [onClick] : elle se touche. */
@Composable
fun StatusBand(tone: Tone, text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) = Surface(
    modifier, shape = RoundedCornerShape(18.dp), color = tone.back, contentColor = tone.front,
) {
    Row(
        (if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(tone.icon, null, Modifier.size(26.dp))
        Text(text, Modifier.weight(1f, fill = onClick != null), fontSize = 18.sp, lineHeight = 23.sp,
            fontWeight = FontWeight.Bold)
        if (onClick != null) Icon(Icons.Next, null, Modifier.size(22.dp))
    }
}
