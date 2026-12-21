package org.temoin.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.temoin.Age
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser

private val Rec = Color(0xFFFF453A)

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Témoin – ordinateur", state = rememberWindowState(width = 900.dp, height = 720.dp)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = Rec)) {
            Surface(Modifier.fillMaxSize()) { App() }
        }
    }
}

private fun chooseFolder(start: File?): File? {
    val c = JFileChooser(start).apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
    return if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile else null
}

@Composable
private fun App() {
    var tab by remember { mutableIntStateOf(0) }
    // Le récepteur vit au niveau de la fenêtre : changer d'onglet ne l'arrête pas et ne perd pas le journal.
    val logs = remember { mutableStateListOf<String>() }
    val receiver = remember { Receiver(File(System.getProperty("user.home"), ".temoin")) { msg -> logs.add(0, msg) } }
    DisposableEffect(Unit) { onDispose { receiver.stop() } }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Témoin", fontSize = 30.sp, fontWeight = FontWeight.Bold)
        TabRow(selectedTabIndex = tab, modifier = Modifier.padding(vertical = 12.dp)) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Recevoir du téléphone") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Vérifier et déchiffrer") })
        }
        if (tab == 0) ReceiveTab(receiver, logs) else VerifyTab()
    }
}

@Composable
private fun ReceiveTab(receiver: Receiver, logs: List<String>) {
    var running by remember { mutableStateOf(receiver.running) }
    var folder by remember { mutableStateOf(receiver.folder) }
    val fp = remember { receiver.fingerprint() }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Le téléphone envoie ses vidéos directement à cet ordinateur, sur le même réseau Wi-Fi, en plus (ou à la place) du NAS.")
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { runCatching { if (running) receiver.stop() else receiver.start() }.onFailure { (logs as MutableList<String>).add(0, "Impossible de démarrer : ${it.message}") }; running = receiver.running }) {
                Text(if (running) "Arrêter la réception" else "Démarrer la réception")
            }
            OutlinedButton(onClick = { chooseFolder(folder)?.let { receiver.folder = it; folder = it } }, enabled = !running) { Text("Dossier : ${folder.path}") }
        }
        Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Sur le téléphone : Réglages › Ordinateur (pair à pair)", fontWeight = FontWeight.SemiBold)
            SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val addrs = remember(running) { receiver.addresses() }
                val ts = addrs.filter { it.tailscale }
                Text("Partout (Tailscale, même si le téléphone est en 4G) :", fontWeight = FontWeight.SemiBold)
                if (ts.isEmpty()) Text("Tailscale n'est pas actif sur cet ordinateur : installez-le depuis tailscale.com/download et connectez-vous avec le même compte que sur le téléphone.", fontSize = 13.sp)
                ts.forEach { Text("  ${it.url}", fontFamily = FontFamily.Monospace) }
                Text("Même Wi-Fi seulement :", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                addrs.filter { !it.tailscale }.forEach { Text("  ${it.url}", fontFamily = FontFamily.Monospace) }
                Text("Utilisateur : ${receiver.user}", fontFamily = FontFamily.Monospace)
                Text("Mot de passe : ${receiver.password}", fontFamily = FontFamily.Monospace)
                Text("Empreinte à comparer :", Modifier.padding(top = 6.dp))
                Text(fp, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            } }
            Text("Touchez « Tester l'envoi » sur le téléphone : il affichera une empreinte, approuvez-la si elle est identique à celle-ci.", fontSize = 13.sp)
            Text("Si le pare-feu demande l'autorisation, acceptez (port ${receiver.port}), y compris pour le réseau Tailscale.", fontSize = 13.sp)
            Text("Conseil : utilisez l'adresse Tailscale sur le téléphone. Elle marche aussi à la maison, et partout ailleurs tant que Tailscale est connecté sur les deux appareils.", fontSize = 13.sp)
        } }
        Text("Journal", fontWeight = FontWeight.SemiBold)
        logs.take(200).forEach { Text(it, fontSize = 13.sp) }
    }
}

@Composable
private fun VerifyTab() {
    var session by remember { mutableStateOf<File?>(null) }
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<Verifier.Report?>(null) }
    var reportFile by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    fun run(decrypt: Boolean) {
        val s = session ?: return
        val id = key.trim().takeIf { it.isNotEmpty() }?.let { k -> runCatching { Age.parseIdentity(k) }.getOrElse { status = "Clé de secours invalide"; return } }
        busy = true; report = null
        // Les vidéos déchiffrées vont sur CET ordinateur, jamais dans le dossier de la prise (qui peut être sur le NAS).
        val outDir = File(System.getProperty("user.home"), "Témoin-déchiffré/${s.name}")
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { Verifier(id).verify(s, if (decrypt) outDir else null) { msg -> status = msg } }
                val out = withContext(Dispatchers.IO) {
                    runCatching { File(s, "rapport-verification.html").apply { writeText(Verifier.html(r)) } }
                        .getOrElse { File(System.getProperty("user.home"), "rapport-verification-${s.name}.html").apply { writeText(Verifier.html(r)) } }
                }
                report = r; reportFile = out
                status = (if (decrypt) "Vidéos déchiffrées dans ${outDir.path}. " else "") + "Rapport : ${out.path}"
            } catch (e: Exception) {
                status = "Erreur : ${e.message}"
            } finally { busy = false }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Choisissez le dossier d'une prise (par exemple Temoin/2026-12-21_22-10-05 sur le NAS ou dans le dossier de réception).")
        OutlinedButton(onClick = { chooseFolder(session)?.let { session = it; report = null } }) { Text(session?.path ?: "Choisir le dossier de la prise") }
        OutlinedTextField(key, { key = it }, label = { Text("Clé de secours (AGE-SECRET-KEY-…), seulement pour les vidéos chiffrées") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { run(false) }, enabled = session != null && !busy) { Text("Vérifier") }
            Button(onClick = { run(true) }, enabled = session != null && !busy) { Text("Vérifier et déchiffrer") }
            reportFile?.let { f -> OutlinedButton(onClick = { runCatching { Desktop.getDesktop().open(f) } }) { Text("Ouvrir le rapport") } }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Text(status, fontSize = 13.sp)
        report?.let { r ->
            Text(if (r.ok) "Aucune modification détectée" else "Anomalies détectées", color = if (r.ok) Color(0xFF7BD88F) else Rec, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            LazyColumn(Modifier.fillMaxSize()) {
                items(r.lines) { l ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text(when (l.ok) { true -> "✔"; false -> "✘"; null -> "–" }, color = when (l.ok) { true -> Color(0xFF7BD88F); false -> Rec; null -> Color.Gray }, modifier = Modifier.width(28.dp))
                        Column { Text(l.what, fontWeight = FontWeight.SemiBold); Text(l.detail, fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}
