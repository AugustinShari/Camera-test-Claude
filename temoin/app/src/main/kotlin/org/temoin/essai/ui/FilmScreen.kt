package org.temoin.essai.ui

import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.temoin.capture.Facing
import org.temoin.essai.R
import org.temoin.essai.send.Shelter
import org.temoin.essai.take.TakeState

/** Ce que l'écran Filmer peut demander. */
class FilmActions(
    val choose: (Facing) -> Unit = {},
    val start: () -> Unit = {},
    val stop: () -> Unit = {},
    val seen: () -> Unit = {},
    val videos: () -> Unit = {},
    val settings: () -> Unit = {},
    /** Autoriser le micro. */
    val microphone: () -> Unit = {},
)

/** Filmer, et savoir si c'est sauvé. [trial] : la vidéo d'essai, qui s'arrête seule. [image] : l'aperçu. */
@Composable
fun FilmScreen(
    state: TakeState, shelter: Shelter, facing: Facing, facings: List<Facing>, actions: FilmActions,
    trial: Boolean = false, image: @Composable () -> Unit,
) {
    var shorts by remember { mutableIntStateOf(0) }
    LaunchedEffect(shorts) {
        if (shorts > 0) {
            delay(3_000)
            shorts = 0
        }
    }
    val sending = stillSending(state, shelter)
    LaunchedEffect(state, sending) {
        if (state is TakeState.Done && !sending) {
            delay(6_000)
            actions.seen()
        }
    }
    val lying = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // L'image est au même endroit du code dans les deux sens : tourner le téléphone la déplace sans la recréer.
    val side = if (lying) WindowInsetsSides.End else WindowInsetsSides.Bottom
    val edge = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(side))
    // Écriture agrandie : la consigne pour arrêter prend deux lignes, et doit rester entière.
    val bar = (96 + 40 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
    Box(Modifier.fillMaxSize().background(Colors.Back)) {
        val room = if (lying) edge.padding(end = 160.dp) else edge.padding(bottom = bar)
        Picture(state, shelter, facing, facings, shorts > 0, lying, actions, room.fillMaxSize(), image)
        if (lying) {
            Column(
                Modifier.align(Alignment.CenterEnd).then(edge).fillMaxHeight().width(160.dp).padding(vertical = 24.dp),
                Arrangement.SpaceBetween, Alignment.CenterHorizontally,
            ) { Controls(state, true, trial, actions) { shorts++ } }
        } else {
            Row(
                Modifier.align(Alignment.BottomCenter).then(edge).fillMaxWidth().height(bar)
                    .padding(horizontal = 16.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically,
            ) { Controls(state, false, trial, actions) { shorts++ } }
        }
    }
}

@Composable
private fun Picture(
    state: TakeState, shelter: Shelter, facing: Facing, facings: List<Facing>, short: Boolean, lying: Boolean,
    actions: FilmActions, modifier: Modifier, image: @Composable () -> Unit,
) = Box(modifier, if (lying) Alignment.Center else Alignment.TopCenter) {
    Box(Modifier.aspectRatio(if (lying) 16f / 9 else 9f / 16)) {
        Overlaid(state, shelter, facing, facings, short, lying, actions, image)
    }
}

@Composable
private fun BoxScope.Overlaid(
    state: TakeState, shelter: Shelter, facing: Facing, facings: List<Facing>, short: Boolean, lying: Boolean,
    actions: FilmActions, image: @Composable () -> Unit,
) {
    image()
    val filmed = filmedMs(state)
    Column(
        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Start))
            .padding(16.dp).widthIn(max = 440.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        phrase(state, shelter, filmed)?.let { p ->
            // Lue à voix haute quand elle change ; avec une durée, elle changerait à chaque seconde.
            val spoken = if (p.until == null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
            val text = p.until?.let { stringResource(p.text, lengthText(it)) } ?: stringResource(p.text)
            StatusBand(p.tone, text, spoken, when (p.leads) {
                Leads.SETTINGS -> actions.settings
                Leads.MICROPHONE -> actions.microphone
                null -> null
            })
        }
        if (state is TakeState.Recording) Elapsed(filmed)
    }
    val low = Modifier.align(if (lying) Alignment.BottomStart else Alignment.BottomCenter)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)).padding(16.dp)
    if (short && state is TakeState.Recording) {
        StatusBand(Tone.PLAIN, stringResource(R.string.stop_short), low.widthIn(max = 440.dp))
    }
    if (!state.busy && facings.size > 1) {
        FacingChoice(facing, actions.choose, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

/** Durée de la prise en cours, à la seconde ; zéro hors d'une prise. */
@Composable
private fun filmedMs(state: TakeState): Long {
    val since = (state as? TakeState.Recording)?.since
    val seconds by produceState(0L, since) {
        while (since != null) {
            value = (SystemClock.elapsedRealtime() - since) / 1000
            delay(200)
        }
        value = 0
    }
    return seconds * 1000
}

@Composable
private fun Elapsed(filmedMs: Long) =
    Row(
        Modifier.background(Colors.Back, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).background(Colors.Record, CircleShape))
        Text(clockText(filmedMs), fontSize = 24.sp, fontWeight = FontWeight.Bold)
    }

@Composable
private fun FacingChoice(facing: Facing, onChoose: (Facing) -> Unit, modifier: Modifier) =
    Row(modifier.background(Colors.Back, CircleShape).padding(4.dp)) {
        for (f in Facing.entries) {
            val on = f == facing
            val name = stringResource(if (f == Facing.BACK) R.string.camera_back_name else R.string.camera_front_name)
            Box(
                Modifier.clip(CircleShape).background(if (on) Colors.Text else Colors.Back)
                    .selectable(on, role = Role.RadioButton) { onChoose(f) }
                    .semantics { contentDescription = name }.size(96.dp, 48.dp),
                Alignment.Center,
            ) {
                Text(
                    stringResource(if (f == Facing.BACK) R.string.camera_back else R.string.camera_front),
                    color = if (on) Colors.Dark else Colors.Text, fontSize = 16.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }

/** Dans une ligne (téléphone droit) ou une colonne (couché) : le bouton rouge reste sous le même pouce. */
@Composable
private fun Controls(
    state: TakeState, lying: Boolean, trial: Boolean, actions: FilmActions, onShort: () -> Unit,
) {
    if (state is TakeState.Recording) {
        Column(
            if (lying) Modifier.fillMaxHeight() else Modifier.fillMaxWidth(),
            Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
        ) {
            StopButton(stringResource(R.string.stop), onShort, actions.stop)
            val hint = if (trial) R.string.trial_hint else R.string.stop_hint
            Text(stringResource(hint), Modifier.widthIn(max = if (lying) 132.dp else 380.dp),
                fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, lineHeight = 20.sp)
        }
        return
    }
    val free = !state.busy
    val videos: @Composable () -> Unit = { Way(Icons.Film, stringResource(R.string.videos), free, actions.videos) }
    val settings: @Composable () -> Unit = {
        Way(Icons.Sliders, stringResource(R.string.settings), free, actions.settings)
    }
    if (lying) settings() else videos()
    StartButton(free, actions.start)
    if (lying) videos() else settings()
}

@Composable
private fun StartButton(enabled: Boolean, onClick: () -> Unit) {
    val name = stringResource(R.string.film)
    Box(
        Modifier.size(84.dp).clip(CircleShape).border(5.dp, if (enabled) Colors.Text else Colors.Line, CircleShape)
            .clickable(enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = name },
        Alignment.Center,
    ) { Box(Modifier.size(66.dp).background(if (enabled) Colors.Record else Colors.Panel, CircleShape)) }
}

@Composable
private fun Way(icon: ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) = Column(
    Modifier.widthIn(min = 104.dp).heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp))
        .clickable(enabled, role = Role.Button, onClick = onClick),
    Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    val color = if (enabled) Colors.Text else Colors.Line
    Icon(icon, null, Modifier.size(26.dp), color)
    Text(text, color = color, fontSize = 15.sp, fontWeight = FontWeight.Medium)
}
