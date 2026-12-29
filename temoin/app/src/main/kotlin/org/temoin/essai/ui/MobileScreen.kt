package org.temoin.essai.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R
import org.temoin.essai.send.Mobile
import org.temoin.essai.send.MobileChoice

/** « En 4G ou 5G » : ce qui part, et la taille de la copie légère. Le choix vaut aussitôt. */
@Composable
fun MobileScreen(choice: MobileChoice, onChoose: (MobileChoice) -> Unit, onBack: () -> Unit) = Column(
    Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding().verticalScroll(rememberScrollState()),
) {
    ScreenTitle(stringResource(R.string.outside), onBack)
    Panel {
        Heading(R.string.mobile_what)
        Column(Modifier.selectableGroup()) {
            for (what in Mobile.entries) {
                val option = choice.copy(what = what)
                val title = when (what) {
                    Mobile.LIGHT -> R.string.mobile_light
                    Mobile.BOTH -> R.string.mobile_both
                    Mobile.HIGH -> R.string.mobile_high
                }
                val cost = if (what == Mobile.HIGH) R.string.mobile_high_cost else R.string.mobile_cost
                Choice(stringResource(title), stringResource(cost, option.megabytes), option == choice) {
                    onChoose(option)
                }
            }
        }
    }
    if (choice.what != Mobile.HIGH) Panel {
        Heading(R.string.mobile_size)
        Column(Modifier.selectableGroup()) {
            Choice(stringResource(R.string.mobile_hd), null, choice.hd) { onChoose(choice.copy(hd = true)) }
            Choice(stringResource(R.string.mobile_small), stringResource(R.string.mobile_small_text), !choice.hd) {
                onChoose(choice.copy(hd = false))
            }
        }
    }
}

@Composable
fun Heading(@StringRes text: Int) =
    Text(stringResource(text), fontSize = 19.sp, fontWeight = FontWeight.Bold)

/** Une réponse parmi d'autres, avec ce qu'elle entraîne. */
@Composable
fun Choice(title: String, text: String?, chosen: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onClick).padding(vertical = 10.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    RadioButton(chosen, null, colors = RadioButtonDefaults.colors(Colors.Good, Colors.Mute))
    Column(Modifier.weight(1f)) {
        Text(title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
        if (text != null) Text(text, color = Colors.Mute, fontSize = 15.sp, lineHeight = 19.sp)
    }
}

/** Le choix en cours, en une phrase, pour Réglages. */
@StringRes
fun summary(choice: MobileChoice) = when (choice.what) {
    Mobile.LIGHT -> R.string.outside_ready_light
    Mobile.BOTH -> R.string.outside_ready_both
    Mobile.HIGH -> R.string.outside_ready_high
}
