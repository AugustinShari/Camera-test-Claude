package org.temoin.essai.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R
import org.temoin.essai.quick.Vibration
import org.temoin.essai.send.MobileChoice
import org.temoin.essai.send.Outside
import org.temoin.essai.send.Shelter

class SettingsActions(
    val back: () -> Unit = {},
    val link: () -> Unit = {},
    val check: () -> Unit = {},
    val unlink: () -> Unit = {},
    val tailscale: () -> Unit = {},
    val mobile: () -> Unit = {},
    val quick: () -> Unit = {},
    val vibrate: (Vibration) -> Unit = {},
    val code: () -> Unit = {},
    val noCode: () -> Unit = {},
    val share: () -> Unit = {},
    val read: () -> Unit = {},
    val record: (Boolean) -> Unit = {},
    val help: () -> Unit = {},
)

/**
 * [checking] : une vérification demandée par la personne est en cours. [outside] : null sans ordinateur relié.
 * [code] : un code d'arrêt existe. [diagnostic] : il s'écrit, ou il est coupé ; null, il ne se coupe pas.
 */
@Composable
fun SettingsScreen(
    version: String, shelter: Shelter, checking: Boolean, outside: Outside?, choice: MobileChoice,
    vibration: Vibration, code: Boolean, diagnostic: Boolean?, actions: SettingsActions,
) = Column(
    Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding().verticalScroll(rememberScrollState()),
) {
    ScreenTitle(stringResource(R.string.settings), actions.back)
    ComputerCard(shelter, checking, actions)
    if (outside != null) OutsideCard(outside, choice, actions.tailscale, actions.link, actions.mobile)
    Panel {
        Text(stringResource(R.string.quick), fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.quick_text), fontSize = 16.sp)
        SecondButton(stringResource(R.string.quick_open), Modifier.fillMaxWidth(), actions.quick)
    }
    StopCodeCard(code, actions)
    Panel {
        Heading(R.string.vibration)
        Column(Modifier.selectableGroup()) {
            for (option in Vibration.entries) {
                val (title, text) = when (option) {
                    Vibration.ALWAYS -> R.string.vibration_always to R.string.vibration_always_text
                    Vibration.FAILURE -> R.string.vibration_failure to R.string.vibration_failure_text
                    Vibration.NEVER -> R.string.vibration_never to R.string.vibration_never_text
                }
                Choice(stringResource(title), stringResource(text), option == vibration) { actions.vibrate(option) }
            }
        }
    }
    DiagnosticCard(diagnostic, actions)
    Panel {
        Heading(R.string.help)
        Text(stringResource(R.string.help_text), fontSize = 16.sp)
        SecondButton(stringResource(R.string.help_open), Modifier.fillMaxWidth(), actions.help)
    }
    Text(stringResource(R.string.version, version), Modifier.padding(horizontal = 24.dp),
        color = Colors.Mute, fontSize = 14.sp)
}

/** [on] null : une version d'essai, qui le garde toujours. */
@Composable
fun DiagnosticCard(on: Boolean?, actions: SettingsActions) = Panel {
    Heading(R.string.diagnostic)
    if (on == false) {
        Text(stringResource(R.string.diagnostic_off), fontSize = 16.sp)
        SecondButton(stringResource(R.string.diagnostic_again), Modifier.fillMaxWidth()) { actions.record(true) }
        return@Panel
    }
    Text(stringResource(R.string.diagnostic_text), fontSize = 16.sp)
    SecondButton(stringResource(R.string.share_diagnostic), Modifier.fillMaxWidth(), actions.share)
    SecondButton(stringResource(R.string.read_diagnostic), Modifier.fillMaxWidth(), actions.read)
    if (on != null) {
        SecondButton(stringResource(R.string.diagnostic_cut), Modifier.fillMaxWidth()) { actions.record(false) }
    }
}

/** Un sujet, dans son cadre. */
@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
        .background(Colors.Panel, RoundedCornerShape(22.dp)).padding(18.dp),
    Arrangement.spacedBy(14.dp), content = content,
)

/** Le fichier tel qu'il serait partagé. */
@Composable
fun DiagnosticScreen(lines: List<String>, onBack: () -> Unit) =
    Column(Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding()) {
        ScreenTitle(stringResource(R.string.diagnostic), onBack)
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(lines) { Text(it, fontSize = 13.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace) }
        }
    }

/** Rien ne peut être filmé sans la caméra. [refused] : Android ne pose plus la question, il faut ses réglages. */
@Composable
fun PermissionScreen(refused: Boolean, onAsk: () -> Unit, onSettings: () -> Unit) = Column(
    Modifier.fillMaxSize().background(Colors.Back).safeDrawingPadding()
        .verticalScroll(rememberScrollState()).padding(24.dp),
    Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
) {
    Text(stringResource(R.string.permission_title), fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold)
    Text(stringResource(if (refused) R.string.permission_refused else R.string.permission_text), fontSize = 18.sp)
    if (refused) MainButton(stringResource(R.string.permission_settings), Modifier.fillMaxWidth(), onSettings)
    else MainButton(stringResource(R.string.permission_go), Modifier.fillMaxWidth(), onAsk)
}
