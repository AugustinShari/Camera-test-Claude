package org.temoin.essai.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.envoi.Link
import org.temoin.essai.R
import org.temoin.essai.send.Shelter

class Status(
    val color: Color, val icon: ImageVector, @StringRes val text: Int, @StringRes val help: Int? = null,
)

/** Ce que l'on sait de l'ordinateur relié, et que faire. */
fun status(s: Shelter, checking: Boolean): Status = when {
    s.link == null ->
        Status(Colors.Wait, Icons.Warning, R.string.computer_none, R.string.computer_none_help)
    checking || s.link == Link.UNKNOWN -> Status(Colors.Mute, Icons.Clock, R.string.computer_checking)
    s.link == Link.GOOD -> Status(Colors.Good, Icons.Shield, R.string.computer_good)
    s.link == Link.SILENT && !s.online -> Status(Colors.Wait, Icons.Clock, R.string.computer_offline)
    s.link == Link.SILENT ->
        Status(Colors.Wait, Icons.Clock, R.string.computer_silent, R.string.computer_silent_help)
    s.link == Link.FULL -> Status(Colors.Wait, Icons.Warning, R.string.computer_full, R.string.computer_full_help)
    s.link == Link.PASSWORD ->
        Status(Colors.Wait, Icons.Warning, R.string.computer_password, R.string.computer_password_help)
    else -> Status(Colors.Wait, Icons.Warning, R.string.computer_stranger, R.string.computer_stranger_help)
}

/** « Mon ordinateur » : est-il relié, répond-il, et que faire sinon. */
@Composable
fun ComputerCard(shelter: Shelter, checking: Boolean, actions: SettingsActions) = Panel {
    var removing by rememberSaveable { mutableStateOf(false) }
    val s = status(shelter, checking)
    Text(stringResource(R.string.computer), fontSize = 19.sp, fontWeight = FontWeight.Bold)
    if (shelter.link != null && removing) {
        Text(stringResource(R.string.computer_remove_text), fontSize = 16.sp)
        MainButton(stringResource(R.string.computer_remove_no), Modifier.fillMaxWidth()) { removing = false }
        SecondButton(stringResource(R.string.computer_remove_yes), Modifier.fillMaxWidth()) {
            removing = false
            actions.unlink()
        }
        return@Panel
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(s.icon, null, Modifier.size(22.dp), s.color)
        Text(stringResource(s.text), color = s.color, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    }
    s.help?.let { Text(stringResource(it), fontSize = 16.sp) }
    if (shelter.link == null) {
        MainButton(stringResource(R.string.computer_link), Modifier.fillMaxWidth(), actions.link)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondButton(stringResource(R.string.computer_check), Modifier.weight(1f), actions.check)
            SecondButton(stringResource(R.string.computer_remove), Modifier.weight(1f)) { removing = true }
        }
    }
}
