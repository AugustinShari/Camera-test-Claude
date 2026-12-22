package org.temoin.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.toComposeImageBitmap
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
        MaterialTheme(colorScheme = darkColorScheme(primary = Rec, onPrimary = Color.White)) {
            Surface(Modifier.fillMaxSize()) { App() }
        }
    }
}

/** QR code noir sur blanc, lisible par la caméra du téléphone. */
private fun qrImage(text: String): androidx.compose.ui.graphics.ImageBitmap {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 600, 600)
    val img = java.awt.image.BufferedImage(m.width, m.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
    for (y in 0 until m.height) for (x in 0 until m.width) img.setRGB(x, y, if (m[x, y]) 0x000000 else 0xFFFFFF)
    return img.toComposeImageBitmap()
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
    // Ouvrir le logiciel suffit pour recevoir : la réception démarre toute seule (désactivable).
    LaunchedEffect(Unit) { if (receiver.autoStart) runCatching { receiver.start() }.onFailure { logs.add(0, "Impossible de démarrer : ${it.message}") } }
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
    LaunchedEffect(Unit) { while (true) { running = receiver.running; kotlinx.coroutines.delay(1000) } }
    var code by remember { mutableIntStateOf(0) }
    var folder by remember { mutableStateOf(receiver.folder) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (running) "Prêt à recevoir : laissez ce logiciel ouvert, les vidéos arrivent toutes seules." else "La réception est arrêtée : les vidéos attendent sur le téléphone.")
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { runCatching { if (running) receiver.stop() else receiver.start() }.onFailure { (logs as MutableList<String>).add(0, "Impossible de démarrer : ${it.message}") }; running = receiver.running }) {
                Text(if (running) "Arrêter la réception" else "Démarrer la réception")
            }
            OutlinedButton(onClick = { chooseFolder(folder)?.let { receiver.folder = it; folder = it } }, enabled = !running) { Text("Dossier : ${folder.path}") }
        }
        val addrs = remember(running, code) { receiver.addresses() }
        val pairing = remember(running, code) { receiver.pairingCode() }
        if (addrs.isEmpty()) Card { Text("Aucun réseau trouvé : reliez cet ordinateur au Wi-Fi ou à la box, puis relancez le logiciel.", Modifier.padding(16.dp)) }
        else Card { Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.background(Color.White).padding(10.dp)) {
                Image(remember(pairing) { qrImage(pairing) }, contentDescription = "QR code d'appairage", modifier = Modifier.size(240.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Relier un téléphone", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Text("1. Ouvrez Témoin sur le téléphone.\n2. Assistant › Mon ordinateur › Scanner le QR code.\n3. Visez ce code : c'est tout.")
                if (addrs.none { it.tailscale }) Text("Pour recevoir aussi quand le téléphone est dehors (4G) : installez Tailscale (gratuit) sur cet ordinateur ET sur le téléphone, avec le même compte, puis scannez à nouveau.", fontSize = 13.sp)
                else Text("Tailscale est actif : les vidéos arriveront de partout, même quand le téléphone est en 4G.", fontSize = 13.sp, color = Color(0xFF7BD88F))
                Text("Ce code contient le mot de passe de réception : ne le montrez qu'à vos téléphones.", fontSize = 12.sp)
            }
        } }
        var details by remember { mutableStateOf(false) }
        TextButton(onClick = { details = !details }) { Text(if (details) "Masquer les détails" else "Le téléphone ne peut pas scanner ? Autres options") }
        if (details) Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Code à copier dans l'app (Assistant › Mon ordinateur › Coller le code) :", fontWeight = FontWeight.SemiBold)
            SelectionContainer { Text(pairing, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
            Text("Adresses : " + addrs.joinToString("  ") { it.url + if (it.tailscale) " (Tailscale)" else "" }, fontSize = 13.sp)
            Text("Si le pare-feu demande l'autorisation, acceptez (port ${receiver.port}), y compris pour le réseau Tailscale.", fontSize = 13.sp)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                var auto by remember { mutableStateOf(receiver.autoStart) }
                Checkbox(auto, { auto = it; receiver.autoStart = it }); Text("Démarrer la réception à l'ouverture du logiciel")
            }
            OutlinedButton(onClick = { receiver.newPassword(); code++; logs.let { (it as MutableList<String>).add(0, "Nouveau mot de passe : scannez à nouveau le QR code sur vos téléphones") } }) { Text("Changer le mot de passe de réception") }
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
