package org.temoin.essai.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.temoin.envoi.Link
import org.temoin.essai.MainActivity
import org.temoin.essai.R
import org.temoin.essai.first.Page
import org.temoin.essai.first.Trial
import org.temoin.essai.quick.QuickButtons
import org.temoin.essai.send.Shelter
import org.temoin.essai.take.TakeState

/**
 * Le premier lancement. [onPage] null : c'est fini. [leave] : revenir d'où l'on vient, quand il est revu depuis
 * l'aide ; null la première fois, où « retour » quitte Témoin.
 */
@Composable
fun Welcome(window: MainActivity, page: Page, onPage: (Page?) -> Unit, onScan: () -> Unit, leave: (() -> Unit)?) {
    val app = window.app
    val shelter by app.sending.state.collectAsStateWithLifecycle()
    val linked = shelter.link != null
    val next = { onPage(page.next(linked)) }
    val before = page.before(linked)?.let { { onPage(it) } } ?: leave
    BackHandler(before != null) { before?.invoke() }
    LaunchedEffect(page) { app.diagnostics.note("premier lancement", "page ${page.ordinal + 1}, reliée : $linked") }
    when (page) {
        Page.PERMISSIONS -> Permissions(window, next)
        Page.COMPUTER -> ComputerPage(
            shelter, window.checking,
            ComputerOffers(onScan, window::shareInstaller, window::checkComputer, next) { onPage(Page.QUICK) },
        )
        Page.TRIAL -> {
            val trial by app.first.trial.collectAsStateWithLifecycle()
            val state by app.takes.state.collectAsStateWithLifecycle()
            TrialPage(trial, state, shelter, window::filmTrial, next, onScan)
        }
        Page.QUICK -> {
            val quick by app.quick.state.collectAsStateWithLifecycle()
            val code by app.stopCode.exists.collectAsStateWithLifecycle()
            val lost = app.first.oldCode && !code
            QuickPage(quick.tile, if (QuickButtons.canAskTile) app.quick::askTile else null, next, lost)
        }
    }
}

@Composable
private fun Permissions(window: MainActivity, next: () -> Unit) {
    var asked by remember { mutableStateOf(false) }
    val ready = remember { window.cameraAllowed && !window.mute }
    // Répondu, ou réglé dans les réglages d'Android : la caméra est là, continuer. Le micro refusé se redit en filmant.
    LaunchedEffect(window.answered, window.cameraAllowed) { if (asked && window.cameraAllowed) next() }
    PermissionsPage(
        window.cameraRefused && !window.cameraAllowed, ready,
        onAsk = {
            asked = true
            if (window.cameraAllowed && !window.mute) next() else window.askPermissions()
        },
        onSettings = {
            asked = true
            window.openSettings()
        },
    )
}

/** [refused] : Android ne pose plus la question, il faut ses réglages. [ready] : tout est déjà autorisé. */
@Composable
fun PermissionsPage(refused: Boolean, ready: Boolean, onAsk: () -> Unit, onSettings: () -> Unit) = WelcomePage(
    Page.PERMISSIONS, if (ready) R.string.welcome_ready else R.string.permission_title,
    when {
        refused -> R.string.permission_refused
        ready -> R.string.welcome_ready_text
        else -> R.string.permission_text
    },
    Offers(if (refused) Offer(R.string.permission_settings, onSettings) else Offer(R.string.permission_go, onAsk)),
    { Logo() },
)

class ComputerOffers(
    val scan: () -> Unit = {}, val installer: () -> Unit = {}, val check: () -> Unit = {}, val next: () -> Unit = {},
    val later: () -> Unit = {},
)

@Composable
fun ComputerPage(shelter: Shelter, checking: Boolean, offers: ComputerOffers) {
    val later = Offer(R.string.welcome_later, offers.later)
    if (shelter.link == null) return WelcomePage(
        Page.COMPUTER, R.string.computer_link, R.string.welcome_computer,
        Offers(Offer(R.string.welcome_scan, offers.scan), Offer(R.string.welcome_installer, offers.installer), later),
        { ComputerPicture() },
    )
    val status = status(shelter, checking)
    val good = shelter.link == Link.GOOD && !checking
    val asking = checking || shelter.link == Link.UNKNOWN
    WelcomePage(
        Page.COMPUTER, if (good) R.string.welcome_linked else title(shelter, status),
        if (good) R.string.welcome_linked_text else remedy(shelter, status),
        when {
            good -> Offers(Offer(R.string.permission_go, offers.next))
            asking -> Offers(later = later)
            shelter.refused -> Offers(Offer(R.string.welcome_rescan, offers.scan), later = later)
            else ->
                Offers(Offer(R.string.computer_check, offers.check), Offer(R.string.welcome_rescan, offers.scan), later)
        },
        { Seal(status.icon, status.color, if (good) Colors.OnGood else Colors.OnWait) },
    )
}

/** « Il » se comprend dans Réglages, sous « Mon ordinateur » ; ici, il faut le nommer. */
private fun title(shelter: Shelter, status: Status) = when (shelter.link) {
    Link.SILENT -> if (shelter.online) R.string.welcome_silent_title else R.string.welcome_offline_title
    Link.PASSWORD -> R.string.welcome_password_title
    Link.STRANGER -> R.string.welcome_stranger_title
    Link.FULL -> R.string.welcome_full_title
    else -> status.text
}

/** Quoi faire, avec les boutons d'ici : « Retirer » n'existe que dans Réglages. */
private fun remedy(shelter: Shelter, status: Status) = when (shelter.link) {
    Link.SILENT -> if (shelter.online) R.string.welcome_silent else R.string.welcome_offline
    Link.PASSWORD -> R.string.welcome_password
    Link.STRANGER -> R.string.welcome_stranger
    else -> status.help ?: R.string.welcome_wait
}

@Composable
fun TrialPage(
    trial: Trial, state: TakeState, shelter: Shelter, onFilm: () -> Unit, onNext: () -> Unit, onScan: () -> Unit,
) {
    val go = Offers(Offer(R.string.permission_go, onNext))
    val later = Offer(R.string.welcome_later, onNext)
    if (trial is Trial.Running || state.busy) return WelcomePage(
        Page.TRIAL, R.string.trial_ending, R.string.trial_keep_on, Offers(), { FiveSeconds() },
    )
    if (trial is Trial.Failed) return WelcomePage(
        Page.TRIAL, R.string.trial_failed, why(trial.why), Offers(Offer(R.string.trial_again, onFilm), later = later),
        { Seal(Icons.Warning, Colors.Alert, Color.White) },
    )
    if (trial !is Trial.Filmed) return WelcomePage(
        Page.TRIAL, R.string.trial_title, R.string.trial_text, Offers(Offer(R.string.trial_go, onFilm), later = later),
        { FiveSeconds() },
    )
    val whole = trial.take in shelter.arrived
    when {
        whole || shelter.done(trial.take) -> WelcomePage(
            Page.TRIAL, R.string.trial_arrived,
            if (whole) R.string.trial_arrived_text else R.string.trial_arrived_light, go,
            { Seal(Icons.Shield, Colors.Good, Colors.OnGood) },
        )
        shelter.link == Link.GOOD || shelter.link == Link.UNKNOWN -> WelcomePage(
            Page.TRIAL, R.string.trial_sending, R.string.trial_keep_on, Offers(later = later),
            { Seal(Icons.Clock, Colors.Wait, Colors.OnWait) },
        )
        else -> {
            val status = status(shelter, false)
            val lost = shelter.refused // rien ne repartira tout seul
            WelcomePage(
                Page.TRIAL, R.string.trial_waiting,
                if (lost) R.string.trial_refused_text else R.string.trial_waiting_text,
                if (lost) Offers(Offer(R.string.welcome_rescan, onScan), later = later) else go,
                { Seal(if (lost) Icons.Warning else Icons.Clock, Colors.Wait, Colors.OnWait) },
            ) {
                Line(status.icon, title(shelter, status), status.color)
                Text(stringResource(remedy(shelter, status)), fontSize = 16.sp, lineHeight = 22.sp)
            }
        }
    }
}

/**
 * [onAdd] null : cet Android ne sait pas le proposer, la personne le fait à la main. [there] : c'est fait.
 * [lostCode] : le code d'arrêt de la 0.9.1 n'est pas repris.
 */
@Composable
fun QuickPage(there: Boolean, onAdd: (() -> Unit)?, onNext: () -> Unit, lostCode: Boolean = false) {
    val start = Offer(R.string.welcome_start, onNext)
    val text = when {
        there -> R.string.quick_tile_first
        onAdd != null -> R.string.welcome_quick_text
        else -> R.string.quick_tile_by_hand
    }
    val offers = if (there || onAdd == null) Offers(start)
        else Offers(Offer(R.string.welcome_quick_add, onAdd), later = Offer(R.string.welcome_later, onNext))
    val title = if (there) R.string.quick else R.string.welcome_quick
    WelcomePage(Page.QUICK, title, text, offers, { TilesPicture() }) {
        if (there) Ready(R.string.quick_tile_ready)
        if (lostCode) Line(Icons.Warning, R.string.welcome_old_code, Colors.Wait)
    }
}

@Composable
private fun Line(icon: ImageVector, text: Int, color: Color) =
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), color)
        Text(stringResource(text), color = color, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    }
