package org.temoin

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

private val Ok = Color(0xFF7BD88F)
private val Warn = Color(0xFFFFC36B)

/** Historique (5C) : chaque prise et ce qui est déjà à l'abri, destination par destination. */
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = remember { Settings(ctx) }
    val root = remember { RecorderService.sessionsRoot(ctx) }
    val dests = remember { Destination.configured(s).associate { it.id to it.label } }
    var items by remember { mutableStateOf<List<SessionSummary>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var toDelete by remember { mutableStateOf<SessionSummary?>(null) }
    val uploaded by RecorderState.uploaded.collectAsState()
    val decoy by RecorderState.decoy.collectAsState()
    BackHandler { onBack() }
    LaunchedEffect(refresh, uploaded, decoy) {
        while (true) {
            items = withContext(Dispatchers.IO) {
                val ids = dests.keys.toList(); val asm = if (s.pcAssembles) setOf("pc") else emptySet()
                val all = SessionSummary.all(root, ids, RecorderState.busy, asm); val fakes = RecorderState.fakes.value; val hidden = RecorderState.hidden.value
                all.flatMap { i ->
                    // Faux arrêt (code de contrainte) : la prise en cours apparaît comme une prise terminée.
                    if (fakes.isNotEmpty() && i.name == RecorderState.currentSession.value)
                        SessionSummary.disguised(root, i, fakes, ids, asm, all.firstOrNull { it.finished }?.timestamped == true, RecorderState.startedAt.value.takeIf { !RecorderState.decoy.value }, RecorderState.counted)
                    else listOf(hidden[i.name]?.let(i::asRemoved) ?: i)
                }
            }
            delay(5_000) // l'état d'envoi évolue pendant que l'écran est ouvert
        }
    }

    toDelete?.let { item -> DeleteDialog(item, s, onDismiss = { toDelete = null }, onDeleted = { toDelete = null; refresh++ }) }

    Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Historique", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Retour") }
        }
        if (dests.isEmpty()) Text("Aucune destination configurée : les vidéos ne sont que sur ce téléphone.", color = Warn, fontSize = 14.sp)
        if (items.isEmpty()) Text("Aucune prise pour l'instant.", color = Mute, modifier = Modifier.padding(top = 24.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
            items(items, key = { "${it.name} ${it.startedAt?.time}" }) { item -> SessionCard(item, dests, onDelete = { toDelete = item }) }
        }
    }
}

@Composable
private fun SessionCard(item: SessionSummary, dests: Map<String, String>, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val date = item.startedAt?.let { SimpleDateFormat("EEEE d MMMM yyyy 'à' HH:mm", Locale.FRANCE).format(it) } ?: item.name
    Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(date.replaceFirstChar { it.uppercase() }, color = Color.White, fontWeight = FontWeight.SemiBold)
            val dur = item.durationMs / 1000
            val tags = listOfNotNull(
                if (dur > 0) "%d min %02d s".format(dur / 60, dur % 60) else null,
                if (item.empty) null else "${item.segments} morceaux",
                if (item.dual) "2 caméras" else null,
                if (item.encrypted) "chiffrée" else null,
                if (item.timestamped) "horodatée" else null,
            )
            Text(tags.joinToString(" · "), color = Mute, fontSize = 13.sp)
            if (!item.finished) Text("● Enregistrement en cours", color = Rec, fontSize = 14.sp)
            if (item.empty) Text("Rien n'a été enregistré : la caméra n'a pas démarré.", color = Warn, fontSize = 14.sp)
            else item.pending.forEach { (id, n) ->
                val label = dests[id] ?: id
                val lost = item.lost[id] ?: 0
                if (lost > 0) Text("– $label : incomplet, $lost morceau${if (lost > 1) "x" else ""} en pleine qualité retiré${if (lost > 1) "s" else ""} du téléphone avant l'envoi", color = Warn, fontSize = 14.sp)
                else if (n == 0) Text("✔ $label : à l'abri", color = Ok, fontSize = 14.sp)
                else Text("… $label : $n fichier(s) en attente", color = Warn, fontSize = 14.sp)
            }
            if (!item.empty) Text(if (item.localBytes > 0) "Sur ce téléphone : %.1f Mo".format(item.localBytes / 1_048_576.0) else "Vidéos retirées de ce téléphone",
                color = Mute, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item.playable?.let {
                    OutlinedButton(onClick = { scope.launch {
                        val f = withContext(Dispatchers.IO) { runCatching { SessionSummary.videoToPlay(item, ctx.cacheDir) }.getOrNull() } ?: return@launch
                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fichiers", f)
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                    } }) { Text("Lire") }
                }
                if (item.encrypted && item.playable == null && item.localBytes > 0)
                    Text("Chiffrée : lisible avec votre clé sur l'ordinateur (logiciel Témoin).", color = Mute, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterVertically))
                if (item.finished && item.localBytes > 0) OutlinedButton(onClick = onDelete) { Text("Retirer du téléphone") }
            }
        }
    }
}

/** Suppression protégée (Q10C) : code d'arrêt demandé s'il existe, avertissement si tout n'est pas encore à l'abri. */
@Composable
private fun DeleteDialog(item: SessionSummary, s: Settings, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, properties = SecureDialog,
        title = { Text("Retirer cette prise du téléphone ?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Seules les vidéos de cette prise, stockées par Témoin, sont retirées de ce téléphone. Rien n'est supprimé sur le NAS, l'ordinateur ou le cloud.")
                if (!item.safeEverywhere) Text("Attention : cette prise n'est pas encore entièrement envoyée partout. La copie du téléphone est peut-être la seule.", color = Warn)
                if (s.stopPin.isNotEmpty()) OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(8) }, label = { Text("Code d'arrêt") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                err?.let { Text(it, color = Color(0xFFFFB4AB)) }
            }
        },
        confirmButton = { TextButton(onClick = {
            val forced = s.duressPin.isNotEmpty() && pin == s.duressPin
            if (s.stopPin.isNotEmpty()) CodeGuard.attempt(ctx, pin) { if (it != s.stopPin && !forced) "Code incorrect" else null }?.let { err = it; pin = ""; return@TextButton }
            when {
                // La prise en cours n'est jamais effacée, quel que soit le code : on fait seulement semblant.
                item.fake != null -> {
                    RecorderState.fakes.value = RecorderState.fakes.value.map { if (it == item.fake) it.copy(removed = item.missingIfRemoved()) else it }
                    RecorderState.hide(ctx, item.name, item.missingIfRemoved(), now = false)
                }
                item.name == RecorderState.currentSession.value -> {}
                forced -> RecorderState.hide(ctx, item.name, item.missingIfRemoved(), now = true) // code de contrainte : tout se passe pareil à l'écran, mais rien n'est effacé
                else -> SessionSummary.deleteLocalVideos(item)
            }
            onDeleted()
        }) { Text("Retirer du téléphone") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } })
}
