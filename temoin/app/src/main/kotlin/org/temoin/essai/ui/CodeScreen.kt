package org.temoin.essai.ui

import android.content.res.Configuration
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.temoin.essai.R
import org.temoin.essai.stop.StopCode
import org.temoin.essai.stop.Why

/**
 * Arrêter la prise : le code, ou l'empreinte à sa place (F12). [wait] : secondes avant le prochain essai.
 * [alert] : ce qui ne va pas dans la prise, à dire au lieu de « La vidéo continue ».
 */
@Composable
fun StopCodeScreen(
    alert: String?, wrong: Boolean, wait: Int, busy: Boolean,
    onCode: (String) -> Unit, onFinger: () -> Unit, onBack: () -> Unit,
) = Halves(R.string.code_title, {
    Refused(wrong, wait)
    StatusBand(if (alert == null) Tone.PLAIN else Tone.ALERT, alert ?: stringResource(R.string.code_goes_on), live())
    MainButton(stringResource(R.string.code_finger), Modifier.fillMaxWidth(), onFinger)
    SecondButton(stringResource(R.string.code_back), Modifier.fillMaxWidth(), onBack)
}) { Keypad(!busy && wait == 0, onCode) }

/** Supprimer [count] vidéos, ou changer d'ordinateur : le même code, ou l'empreinte à sa place (D25, D26). */
@Composable
fun OwnerCodeScreen(
    why: Why, count: Int, wrong: Boolean, wait: Int, busy: Boolean,
    onCode: (String) -> Unit, onFinger: () -> Unit, onNo: () -> Unit,
) = Halves(R.string.ask_title, {
    Refused(wrong, wait)
    val what = when (why) {
        Why.DELETE -> pluralStringResource(R.plurals.ask_delete, count, count)
        Why.LINK -> stringResource(R.string.ask_link)
        Why.UNLINK -> stringResource(R.string.ask_unlink)
    }
    Text(what + " " + stringResource(R.string.ask_which), fontSize = 17.sp, lineHeight = 23.sp)
    MainButton(stringResource(why.finger), Modifier.fillMaxWidth(), onFinger)
    SecondButton(stringResource(why.no), Modifier.fillMaxWidth(), onNo)
}) { Keypad(!busy && wait == 0, onCode) }

/** Mauvais code, ou combien de temps attendre. */
@Composable
private fun Refused(wrong: Boolean, wait: Int) {
    if (wait > 0) {
        // Lu à voix haute, le temps ne change que toutes les trente secondes, au lieu de parler sans arrêt.
        val said = AnnotatedString(stringResource(R.string.code_wait, waitText((wait + 29) / 30 * 30)))
        StatusBand(Tone.WAIT, stringResource(R.string.code_wait, waitText(wait)), Modifier.fillMaxWidth()
            .clearAndSetSemantics { text = said; liveRegion = LiveRegionMode.Polite })
    } else if (wrong) StatusBand(Tone.ALERT, stringResource(R.string.code_wrong), live())
}

private fun live() = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }

/** Choisir un code, tapé deux fois : une faute de frappe ne se verrait qu'au moment d'arrêter. */
@Composable
fun NewCodeScreen(onCode: (String) -> Unit, onBack: () -> Unit) {
    var first by remember { mutableStateOf<String?>(null) }
    var different by remember { mutableStateOf(false) }
    Halves(if (first == null) R.string.code_new else R.string.code_again, {
        if (different) StatusBand(Tone.ALERT, stringResource(R.string.code_different), Modifier.fillMaxWidth())
        Text(stringResource(R.string.code_new_text), fontSize = 17.sp, lineHeight = 23.sp)
        SecondButton(stringResource(R.string.code_cancel), Modifier.fillMaxWidth(), onBack)
    }) {
        Keypad(true) { typed ->
            different = first != null && typed != first
            when (first) {
                null -> first = typed
                typed -> onCode(typed)
                else -> first = null
            }
        }
    }
}

/** L'explication au-dessus du clavier ; à côté, téléphone couché. Rien de ce qui est dessous ne se touche. */
@Composable
private fun Halves(title: Int, words: @Composable ColumnScope.() -> Unit, keypad: @Composable () -> Unit) {
    Secret()
    val lying = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val all = Modifier.fillMaxSize().background(Colors.Back).pointerInput(Unit) {}.safeDrawingPadding()
    val gap = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
    val said: @Composable ColumnScope.() -> Unit = {
        Text(stringResource(title), fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
        words()
    }
    if (lying) {
        Row(all.padding(horizontal = 24.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), gap, content = said)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), gap, Alignment.CenterHorizontally) {
                keypad()
            }
        }
    } else {
        Column(all.verticalScroll(rememberScrollState()).padding(24.dp), gap, Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth(), gap, content = said)
            keypad()
        }
    }
}

/** Ni capture ni partage d'écran tant que l'on tape : chaque touche s'éclaire sous le doigt (S5). */
@Composable
private fun Secret() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/** Les chiffres. Après chaque « Valider », tout est effacé. */
@Composable
private fun Keypad(enabled: Boolean, onCode: (String) -> Unit) {
    var typed by remember { mutableStateOf("") }
    Column(Modifier.widthIn(max = 320.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Dots(typed.length)
        for (row in listOf("123", "456", "789")) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            for (digit in row) Key("$digit", enabled) { if (typed.length < StopCode.LENGTH.last) typed += digit }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Key("⌫", enabled && typed.isNotEmpty(), stringResource(R.string.code_erase)) { typed = typed.dropLast(1) }
            Key("0", enabled) { if (typed.length < StopCode.LENGTH.last) typed += "0" }
            Key(stringResource(R.string.code_ok), enabled && typed.length in StopCode.LENGTH) {
                onCode(typed)
                typed = ""
            }
        }
    }
}

/** Combien de chiffres sont tapés, jamais lesquels. */
@Composable
private fun Dots(count: Int) {
    val said = stringResource(R.string.code_typed, count)
    Row(
        Modifier.heightIn(min = 24.dp).clearAndSetSemantics { contentDescription = said },
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        repeat(maxOf(count, StopCode.LENGTH.first)) {
            Box(Modifier.size(14.dp).background(if (it < count) Colors.Text else Colors.Line, CircleShape))
        }
    }
}

@Composable
private fun Key(text: String, enabled: Boolean, said: String = text, onClick: () -> Unit) = Box(
    Modifier.size(88.dp, 64.dp).clip(CircleShape).background(Colors.Panel)
        .clickable(enabled, role = Role.Button, onClick = onClick)
        .semantics { if (said != text) contentDescription = said },
    Alignment.Center,
) {
    val size = if (text.length > 1) 20.sp else 28.sp
    Text(text, color = if (enabled) Colors.Text else Colors.Line, fontSize = size, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center)
}

private fun waitText(seconds: Int) = if (seconds > 60) "${(seconds + 59) / 60} min" else "$seconds s"

/** « Code d'arrêt », dans Réglages. */
@Composable
fun StopCodeCard(exists: Boolean, actions: SettingsActions) = Panel {
    Heading(R.string.code)
    if (exists) Ready(R.string.code_there)
    Text(stringResource(R.string.code_text), fontSize = 16.sp)
    if (exists) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondButton(stringResource(R.string.code_change), Modifier.weight(1f), actions.code)
            SecondButton(stringResource(R.string.code_remove), Modifier.weight(1f), actions.noCode)
        }
    } else {
        SecondButton(stringResource(R.string.code_create), Modifier.fillMaxWidth(), actions.code)
    }
}
